package dev.inkboard.transit.cache;

import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Departure cache per (provider id, stop id).
 *
 * <p>Three ways to read, by caller:
 * <ul>
 *   <li>{@link #snapshot} – <b>render paths</b> (widgets, Kindle image, {@code CommuteDepartureService}). Never
 *       waits: returns the last known state at once, and if the entry is due starts one background refresh on the
 *       refresh executor (single flight). A cold cache answers {@link DepartureSnapshot#loading() loading}.</li>
 *   <li>{@link #get} – convenience for non-render callers that like a current answer: like {@link #snapshot}, but
 *       waits for a due refresh at most {@code refreshGrace} (default 200 ms) when data is known, and at most
 *       {@code waitTimeout} on a cold cache. Not for render paths.</li>
 *   <li>{@link #fetchNowBlocking} – explicit actions ("test provider" button): refreshes regardless of the TTL
 *       (still rate limited) and waits up to {@code waitTimeout} for the result.</li>
 * </ul>
 *
 * <p>Rules:
 * <ul>
 *   <li>TTL (default 60 s) counted from the last fetch <em>attempt</em>, so a failing provider is retried at
 *       most once per TTL as well. An attempt that lies in the future (wall clock stepped back) counts as
 *       expired.</li>
 *   <li>Single flight: at most one refresh per key runs; it runs on the refresh executor (in the app the
 *       {@code ManagedExecutorService}) and is bounded by the HTTP client's overall deadline.</li>
 *   <li>Rate limit per provider ({@link RateLimiters}); a rejected fetch counts as a failed attempt
 *       ({@code RATE_LIMITED}) and makes no request.</li>
 *   <li>Stale on error: after a failed attempt the last good data is returned, marked stale with its age, until
 *       it is older than {@code maxStaleAge} (then it is dropped and only the error remains).</li>
 *   <li>At most {@code maxEntries} keys; the least recently attempted key is evicted first.</li>
 * </ul>
 * The cached list is the provider's unfiltered answer ({@link DepartureFilter#NONE}, {@code fetchLimit}
 * entries), so commutes with different filters on the same stop share one request.
 */
public final class DepartureCache {

    public static final Duration DEFAULT_TTL = Duration.ofSeconds(60);
    public static final Duration DEFAULT_MAX_STALE_AGE = Duration.ofHours(2);
    public static final int DEFAULT_FETCH_LIMIT = 40;
    /** {@link #get} with known data waits at most this long for a due refresh. */
    public static final Duration DEFAULT_REFRESH_GRACE = Duration.ofMillis(200);
    /**
     * Longest wait of {@link #get} on a cold cache and of {@link #fetchNowBlocking}: the HTTP client's overall
     * deadline (10 s) plus a margin.
     */
    public static final Duration DEFAULT_WAIT_TIMEOUT = Duration.ofSeconds(15);
    /** Upper bound of cached (provider, stop) keys; a household has a handful. */
    public static final int DEFAULT_MAX_ENTRIES = 64;
    /**
     * The prefetch's own budget per provider and TTL: at most this many distinct stops are prefetched per TTL. The
     * prefetch asks for each stop once per TTL (deduplicated), so its volume is the number of active stops per TTL
     * by construction; the budget only caps unusual configurations (the stops then take turns, oldest data first).
     * Separate from the interactive bucket ({@link RateLimiters}) so previews and renders cannot starve it.
     */
    public static final int PREFETCH_BUDGET = 12;
    /** Longest pause after repeated failures of a provider (exponential backoff starting at one TTL). */
    public static final Duration MAX_BACKOFF = Duration.ofMinutes(5);

    private static final ThreadFactory DEFAULT_THREADS = Thread.ofVirtual().name("inkboard-transit-refresh-", 0)
            .factory();
    /** Fallback when no executor is passed: one virtual thread per refresh. The app passes its managed executor. */
    public static final Executor VIRTUAL_THREADS = r -> DEFAULT_THREADS.newThread(r).start();

    private record Key(String providerId, String stopId) {
    }

    private record Entry(List<Departure> data, Instant fetchedAt, Instant attemptedAt,
                         TransitProviderException error) {
    }

    /**
     * A provider that failed {@code failures} times in a row: no background request before {@code until}.
     *
     * @param failures consecutive failed requests (requests that were made; the own rate limit does not count)
     * @param until    first instant a background refresh may ask the provider again
     */
    public record Backoff(int failures, Instant until) {
    }

    private final Clock clock;
    private final Duration ttl;
    private final Duration maxStaleAge;
    private final RateLimiters rateLimiters;
    private final int fetchLimit;
    private final Executor refreshExecutor;
    private final Duration refreshGrace;
    private final Duration waitTimeout;
    private final int maxEntries;
    private final Map<Key, Entry> entries = new ConcurrentHashMap<>();
    private final Map<Key, Flight> inFlight = new ConcurrentHashMap<>();
    private final Duration prefetchAfter;
    private final RateLimiters prefetchBudget;
    private final Map<String, Backoff> backoffs = new ConcurrentHashMap<>();

    /** A running refresh and when it started (cache clock). */
    private static final class Flight extends CompletableFuture<Entry> {
        final Instant startedAt;

        Flight(Instant startedAt) {
            this.startedAt = startedAt;
        }
    }

    /** Refreshes on virtual threads, default grace, wait timeout and size. */
    public DepartureCache(Clock clock, Duration ttl, Duration maxStaleAge, RateLimiters rateLimiters, int fetchLimit) {
        this(clock, ttl, maxStaleAge, rateLimiters, fetchLimit, VIRTUAL_THREADS, DEFAULT_REFRESH_GRACE,
                DEFAULT_WAIT_TIMEOUT, DEFAULT_MAX_ENTRIES);
    }

    /**
     * @param refreshExecutor runs background refreshes (app: {@code ManagedExecutorService}; tests: a direct or
     *                        controllable executor)
     * @param refreshGrace    longest wait of {@link #get} for a due refresh when data is known
     * @param waitTimeout     longest wait of {@link #get} on a cold cache and of {@link #fetchNowBlocking}
     * @param maxEntries      maximum number of cached keys
     */
    public DepartureCache(Clock clock, Duration ttl, Duration maxStaleAge, RateLimiters rateLimiters, int fetchLimit,
                          Executor refreshExecutor, Duration refreshGrace, Duration waitTimeout, int maxEntries) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ttl = Objects.requireNonNull(ttl, "ttl");
        this.maxStaleAge = Objects.requireNonNull(maxStaleAge, "maxStaleAge");
        this.rateLimiters = Objects.requireNonNull(rateLimiters, "rateLimiters");
        this.refreshExecutor = Objects.requireNonNull(refreshExecutor, "refreshExecutor");
        this.refreshGrace = Objects.requireNonNull(refreshGrace, "refreshGrace");
        this.waitTimeout = Objects.requireNonNull(waitTimeout, "waitTimeout");
        if (ttl.isNegative() || ttl.isZero() || maxStaleAge.compareTo(ttl) < 0) {
            throw new IllegalArgumentException("ttl must be positive and maxStaleAge >= ttl");
        }
        if (fetchLimit < 1 || maxEntries < 1) {
            throw new IllegalArgumentException("fetchLimit and maxEntries must be at least 1");
        }
        if (refreshGrace.isNegative() || waitTimeout.isZero() || waitTimeout.isNegative()) {
            throw new IllegalArgumentException("refreshGrace must not be negative, waitTimeout must be positive");
        }
        this.fetchLimit = fetchLimit;
        this.maxEntries = maxEntries;
        // a little below the TTL, so a scheduler tick that comes a few seconds early does not skip a whole period
        this.prefetchAfter = ttl.minus(ttl.dividedBy(4));
        this.prefetchBudget = new RateLimiters(clock, PREFETCH_BUDGET, PREFETCH_BUDGET, ttl);
    }

    public static DepartureCache withDefaults(Clock clock) {
        return withDefaults(clock, VIRTUAL_THREADS);
    }

    public static DepartureCache withDefaults(Clock clock, Executor refreshExecutor) {
        return new DepartureCache(clock, DEFAULT_TTL, DEFAULT_MAX_STALE_AGE, RateLimiters.withDefaults(clock),
                DEFAULT_FETCH_LIMIT, refreshExecutor, DEFAULT_REFRESH_GRACE, DEFAULT_WAIT_TIMEOUT,
                DEFAULT_MAX_ENTRIES);
    }

    /**
     * For render paths: the last known state, immediately. Starts one background refresh if the entry is due
     * (or missing). Never waits for the network, never throws for provider failures.
     */
    public DepartureSnapshot snapshot(DepartureProvider provider, String stopId) {
        Key key = new Key(provider.id(), stopId);
        CompletableFuture<Entry> refresh = refreshIfDue(provider, stopId, key);
        return current(key, refresh);
    }

    /**
     * Last known state, refreshed if due; waits for that refresh at most {@code refreshGrace} when data is known
     * and at most {@code waitTimeout} on a cold cache. <b>Not for render paths</b>, use {@link #snapshot}.
     */
    public DepartureSnapshot get(DepartureProvider provider, String stopId) {
        Key key = new Key(provider.id(), stopId);
        boolean hasData = hasData(entries.get(key));
        CompletableFuture<Entry> refresh = refreshIfDue(provider, stopId, key);
        Duration wait = hasData ? refreshGrace : waitTimeout;
        if (refresh != null && !refresh.isDone() && await(refresh, wait) == Await.TIMEOUT && !hasData) {
            return DepartureSnapshot.error(new TransitProviderException(Kind.NETWORK,
                    "no data yet: update still running after " + wait.toMillis() + " ms")).withRefreshing(true);
        }
        return current(key, refresh);
    }

    /**
     * The last known state without starting anything (admin previews at another clock, render clocks outside the
     * fetch times).
     */
    public DepartureSnapshot peek(DepartureProvider provider, String stopId) {
        Key key = new Key(provider.id(), stopId);
        CompletableFuture<Entry> running = inFlight.get(key);
        if (!entries.containsKey(key)) {
            // nothing known: no data and no error (not "update failed": nobody tried)
            return DepartureSnapshot.loadingSnapshot().withRefreshing(running != null && !running.isDone());
        }
        return current(key, running);
    }

    /** When the stop was last asked for; empty if never (or evicted). */
    public Optional<Instant> lastAttempt(String providerId, String stopId) {
        Entry e = entries.get(new Key(providerId, stopId));
        return e == null ? Optional.empty() : Optional.of(e.attemptedAt());
    }

    /** The provider's backoff after failed requests; empty while it works (status page). */
    public Optional<Backoff> backoff(String providerId) {
        return Optional.ofNullable(backoffs.get(providerId));
    }

    /**
     * Explicit, blocking fetch for non-render actions such as a "test provider" button: refreshes regardless of
     * the TTL and of a backoff (rate limit still applies; joins a refresh that is already running) and waits up to
     * {@code waitTimeout}.
     */
    public DepartureSnapshot fetchNowBlocking(DepartureProvider provider, String stopId) {
        Key key = new Key(provider.id(), stopId);
        abandonIfHung(key);
        CompletableFuture<Entry> refresh = inFlight.get(key);
        if (refresh == null) {
            if (!rateLimiters.tryAcquire(provider.id())) {
                // no request was made: the cached state stays as it is (no stale marker for the boards)
                return fallback(key, new TransitProviderException(Kind.RATE_LIMITED,
                        "local rate limit for provider " + provider.id() + " reached"));
            }
            refresh = startRefresh(provider, stopId, key, true, true);
        }
        Await result = await(refresh, waitTimeout);
        if (result == Await.TIMEOUT) {
            return fallback(key, new TransitProviderException(Kind.NETWORK,
                    "update still running after " + waitTimeout.toMillis() + " ms")).withRefreshing(true);
        }
        if (result == Await.INTERRUPTED) {
            return fallback(key, new TransitProviderException(Kind.NETWORK, "interrupted while waiting for update"));
        }
        return current(key, refresh);
    }

    /** Removes entries whose last attempt is older than {@code maxAge} (commutes that were deleted or idle). */
    public void prune(Duration maxAge) {
        Instant limit = clock.instant().minus(maxAge);
        entries.entrySet().removeIf(e -> e.getValue().attemptedAt().isBefore(limit));
    }

    /**
     * Forgets everything cached for a provider id (its configuration changed: base URL, key). A refresh of the old
     * configuration that is still running stores nothing (it is no longer the key's refresh).
     */
    public void invalidate(String providerId) {
        entries.keySet().removeIf(key -> key.providerId().equals(providerId));
        inFlight.entrySet().removeIf(entry -> entry.getKey().providerId().equals(providerId));
        backoffs.remove(providerId);
    }

    /**
     * Waits (bounded, real time) until no refresh is running. For tests that share one cache across cases, so a
     * background refresh of the previous case cannot land in the next one; never called on a render path.
     *
     * @return true if idle within the timeout
     */
    public boolean awaitIdle(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!inFlight.isEmpty()) {
            if (System.nanoTime() - deadline > 0) {
                return false;
            }
            Thread.sleep(10);
        }
        return true;
    }

    /** Number of cached keys (tests, status page). */
    public int size() {
        return entries.size();
    }

    /** True while a refresh for the key runs (tests, status page). */
    public boolean isRefreshing(String providerId, String stopId) {
        CompletableFuture<Entry> f = inFlight.get(new Key(providerId, stopId));
        return f != null && !f.isDone();
    }

    /**
     * For the background scheduler ({@code ManagedScheduledExecutorService} every 30 s, for the stops of commutes
     * inside their lead time or window): starts a background refresh about once per TTL per stop (when the last
     * attempt is at least 3/4 TTL old, or there is none), so a render finds data at most about one TTL old. Uses the
     * prefetch's own budget ({@link #PREFETCH_BUDGET} per provider and TTL): an exhausted budget, a provider in
     * {@linkplain #backoff backoff} or a running refresh start nothing and record nothing. Never waits.
     *
     * @return true if a new refresh was started by this call
     */
    public boolean prefetch(DepartureProvider provider, String stopId) {
        Key key = new Key(provider.id(), stopId);
        abandonIfHung(key);
        Entry e = entries.get(key);
        Instant now = clock.instant();
        if (e != null && !now.isBefore(e.attemptedAt()) && now.isBefore(e.attemptedAt().plus(prefetchAfter))) {
            return false;
        }
        if (backingOff(provider.id(), now) || inFlight.containsKey(key)
                || !prefetchBudget.tryAcquire(provider.id())) {
            return false;
        }
        CompletableFuture<Entry> before = inFlight.get(key);
        CompletableFuture<Entry> started = startRefresh(provider, stopId, key, true, true);
        return started != before;
    }

    private CompletableFuture<Entry> refreshIfDue(DepartureProvider provider, String stopId, Key key) {
        abandonIfHung(key);
        Entry e = entries.get(key);
        Instant now = clock.instant();
        if ((e == null || expired(e, now)) && !backingOff(provider.id(), now)) {
            CompletableFuture<Entry> running = inFlight.get(key);
            if (running != null) {
                return running;
            }
            if (!rateLimiters.tryAcquire(provider.id())) {
                // no request was made: nothing is recorded (no attempt time, no error); the caller shows what is
                // known, a cold cache a transient "rate limited", and a later render tries again
                return LIMITED;
            }
            return startRefresh(provider, stopId, key, false, true);
        }
        return inFlight.get(key);
    }

    /** {@link #refreshIfDue}: the interactive bucket refused, nothing was started or recorded. */
    private static final CompletableFuture<Entry> LIMITED = CompletableFuture.completedFuture(null);

    /** True while a failing provider pauses (a backoff far in the future, wall clock stepped back, is ignored). */
    private boolean backingOff(String providerId, Instant now) {
        Backoff b = backoffs.get(providerId);
        return b != null && now.isBefore(b.until()) && now.isAfter(b.until().minus(MAX_BACKOFF).minus(ttl));
    }

    /**
     * Failures that say the provider as a whole is unusable right now (unreachable, timeout, HTTP errors incl. 5xx,
     * credentials, its own rate limit, address or configuration refused): they back off the provider. Errors about one
     * stop or one answer ({@code UNKNOWN_STOP}, {@code PROVIDER_ERROR} messages, {@code PARSE}, {@code TOO_LARGE}, an
     * unexpected exception) only affect that stop; it is retried once per TTL like any failed attempt. Two exceptions
     * make them provider-wide: an answer that is not the provider's format at all
     * ({@link TransitProviderException#providerWide()}, e.g. an HTML maintenance page with status 200), and the case
     * that every recently asked stop of the provider fails ({@link #everyStopFailing}).
     */
    static boolean providerLevel(Kind kind) {
        return switch (kind) {
            case NETWORK, HTTP_STATUS, AUTH, RATE_LIMITED, URL_REJECTED, NOT_CONFIGURED -> true;
            case UNKNOWN_STOP, PROVIDER_ERROR, PARSE, TOO_LARGE -> false;
        };
    }

    /**
     * A per-stop failure counts as an outage of the provider when it is not alone: at least one <em>other</em> stop of
     * the provider was asked within the last two TTLs (one prefetch round, whatever the order of the stops in it) and
     * the latest attempt of every such stop failed too. A single wrong stop next to healthy ones never trips it; a
     * whole-server error answered per stop (EFA {@code systemMessages}, a maintenance answer in the provider's format)
     * does after one round.
     */
    private boolean everyStopFailing(String providerId, String stopId, Instant attempt) {
        Instant recent = attempt.minus(ttl.multipliedBy(2));
        boolean other = false;
        for (Map.Entry<Key, Entry> e : entries.entrySet()) {
            Key key = e.getKey();
            Entry entry = e.getValue();
            if (!key.providerId().equals(providerId) || key.stopId().equals(stopId) || entry.attemptedAt() == null
                    || entry.attemptedAt().isBefore(recent)) {
                continue;
            }
            if (entry.error() == null) {
                return false;
            }
            other = true;
        }
        return other;
    }

    /** A success resets; each failed request doubles the pause: one TTL, two, four, … at most {@link #MAX_BACKOFF}. */
    private void recordOutcome(String providerId, Instant attempt, boolean success) {
        if (success) {
            backoffs.remove(providerId);
            return;
        }
        backoffs.compute(providerId, (id, previous) -> {
            int failures = previous == null ? 1 : Math.min(previous.failures() + 1, 1000);
            Duration delay = ttl.multipliedBy(1L << Math.min(failures - 1, 20));
            Duration cap = MAX_BACKOFF.compareTo(ttl) > 0 ? MAX_BACKOFF : ttl;
            return new Backoff(failures, attempt.plus(delay.compareTo(cap) > 0 ? cap : delay));
        });
    }

    /**
     * A refresh that runs longer than {@code waitTimeout} (lost task, provider ignoring the HTTP deadline) counts as
     * failed: the attempt is recorded (data turns stale and is dropped after {@code maxStaleAge}), the key is
     * released for a new refresh, and a late result of the old one is discarded.
     */
    private void abandonIfHung(Key key) {
        Flight f = inFlight.get(key);
        Instant now = clock.instant();
        if (f == null || f.isDone() || !now.isAfter(f.startedAt.plus(waitTimeout))) {
            return;
        }
        if (inFlight.remove(key, f)) {
            Entry failed = attemptFailed(entries.get(key), now, new TransitProviderException(Kind.NETWORK,
                    "update did not finish within " + waitTimeout.toMillis() + " ms"));
            store(key, failed);
            f.complete(failed);
        }
    }

    /** Starts a refresh on the executor unless one is running (then returns that one). */
    private CompletableFuture<Entry> startRefresh(DepartureProvider provider, String stopId, Key key,
                                                  boolean force, boolean tokenHeld) {
        abandonIfHung(key);
        Flight mine = new Flight(clock.instant());
        Flight running = inFlight.putIfAbsent(key, mine);
        if (running != null) {
            return running;
        }
        Entry current = entries.get(key);
        if (!force && current != null && !expired(current, clock.instant())) {
            // another refresh finished between the check and putIfAbsent
            inFlight.remove(key, mine);
            mine.complete(current);
            return mine;
        }
        try {
            refreshExecutor.execute(() -> runRefresh(provider, stopId, key, mine, tokenHeld));
        } catch (RuntimeException e) {
            // RejectedExecutionException, but also IllegalStateException & co. from a proxied or stopped managed
            // executor: the render path must not throw and the key must not stay "refreshing"
            finish(key, mine, attemptFailed(entries.get(key), clock.instant(), new TransitProviderException(
                    Kind.PROVIDER_ERROR, "update could not be scheduled (" + e.getClass().getSimpleName() + ")")));
        }
        return mine;
    }

    private void runRefresh(DepartureProvider provider, String stopId, Key key, Flight mine, boolean tokenHeld) {
        Entry entry = null;
        try {
            entry = fetch(provider, stopId, entries.get(key), tokenHeld);
        } catch (Throwable t) {
            // only VirtualMachineErrors get here (fetch records everything else); record the attempt anyway
            entry = attemptFailed(entries.get(key), clock.instant(), new TransitProviderException(
                    Kind.PROVIDER_ERROR, "update failed (" + t.getClass().getSimpleName() + ")"));
            throw t;
        } finally {
            finish(key, mine, entry);
        }
    }

    /** Stores the result if {@code mine} is still the key's refresh (not abandoned), then releases the key. */
    private void finish(Key key, Flight mine, Entry entry) {
        if (inFlight.get(key) == mine) {
            store(key, entry);
            inFlight.remove(key, mine);
        }
        mine.complete(entry);
    }

    /** Stores and evicts the least recently attempted other keys above {@code maxEntries}; never the new one. */
    private void store(Key key, Entry entry) {
        entries.put(key, entry);
        while (entries.size() > maxEntries) {
            var oldest = entries.entrySet().stream()
                    .filter(en -> !en.getKey().equals(key))
                    .min(Comparator.comparing(en -> en.getValue().attemptedAt()));
            if (oldest.isEmpty()) {
                return;
            }
            entries.remove(oldest.get().getKey(), oldest.get().getValue());
        }
    }

    private Entry fetch(DepartureProvider provider, String stopId, Entry previous, boolean tokenHeld) {
        Instant attempt = clock.instant();
        TransitProviderException error;
        if (!tokenHeld && !rateLimiters.tryAcquire(provider.id())) {
            error = new TransitProviderException(Kind.RATE_LIMITED,
                    "local rate limit for provider " + provider.id() + " reached");
        } else {
            try {
                List<Departure> data = provider.departures(stopId, attempt, fetchLimit, DepartureFilter.NONE);
                recordOutcome(provider.id(), attempt, true);
                return new Entry(List.copyOf(data), attempt, attempt, null);
            } catch (TransitProviderException e) {
                error = e;
                if (!providerLevel(e.kind()) && !e.providerWide() && !everyStopFailing(provider.id(), stopId, attempt)) {
                    // the provider answered; the problem concerns this stop (or its answer) only: no provider backoff
                    recordOutcome(provider.id(), attempt, true);
                    return attemptFailed(previous, attempt, error);
                }
            } catch (VirtualMachineError e) {
                throw e;
            } catch (RuntimeException | Error e) {
                // any other failure (incl. LinkageError such as NoClassDefFoundError) is a failed attempt, so the TTL
                // limits retries; class name only: messages of unexpected exceptions may contain request data
                error = new TransitProviderException(Kind.PROVIDER_ERROR,
                        "unexpected error in provider " + provider.id() + " (" + e.getClass().getSimpleName() + ")");
                if (!everyStopFailing(provider.id(), stopId, attempt)) {
                    // a defect on our side for this answer, not an outage of the provider: no backoff
                    return attemptFailed(previous, attempt, error);
                }
            }
            recordOutcome(provider.id(), attempt, false);
        }
        return attemptFailed(previous, attempt, error);
    }

    private static Entry attemptFailed(Entry previous, Instant attempt, TransitProviderException error) {
        if (hasData(previous)) {
            return new Entry(previous.data(), previous.fetchedAt(), attempt, error);
        }
        return new Entry(List.of(), null, attempt, error);
    }

    private static boolean hasData(Entry e) {
        return e != null && e.fetchedAt() != null;
    }

    /**
     * Expired after the TTL, and also when the attempt lies in the future: the wall clock was stepped back (manual
     * correction, VM restore); without this the entry would count as fresh until the clock caught up.
     */
    private boolean expired(Entry e, Instant now) {
        return now.isBefore(e.attemptedAt()) || !now.isBefore(e.attemptedAt().plus(ttl));
    }

    private DepartureSnapshot current(Key key, CompletableFuture<Entry> refresh) {
        boolean refreshing = refresh != null && !refresh.isDone();
        Entry e = entries.get(key);
        if (e == null && refresh == LIMITED) {
            return DepartureSnapshot.error(new TransitProviderException(Kind.RATE_LIMITED,
                    "local rate limit reached, no request made"));
        }
        if (e == null) {
            return refreshing ? DepartureSnapshot.loadingSnapshot()
                    : DepartureSnapshot.error(new TransitProviderException(Kind.PROVIDER_ERROR, "update failed"));
        }
        return toSnapshot(e, clock.instant()).withRefreshing(refreshing);
    }

    private DepartureSnapshot toSnapshot(Entry e, Instant now) {
        if (e.fetchedAt() == null) {
            return DepartureSnapshot.error(e.error());
        }
        Duration age = Duration.between(e.fetchedAt(), now);
        if (age.isNegative()) {
            age = Duration.ZERO;
        }
        if (e.error() != null && age.compareTo(maxStaleAge) > 0) {
            return DepartureSnapshot.error(e.error());
        }
        return new DepartureSnapshot(e.data(), e.fetchedAt(), age, e.error() != null, e.error());
    }

    /** Last good data marked stale with {@code error}, or an error snapshot if there is none. */
    private DepartureSnapshot fallback(Key key, TransitProviderException error) {
        Entry previous = entries.get(key);
        if (!hasData(previous)) {
            return DepartureSnapshot.error(error);
        }
        return toSnapshot(new Entry(previous.data(), previous.fetchedAt(), previous.attemptedAt(), error),
                clock.instant());
    }

    private enum Await { DONE, TIMEOUT, INTERRUPTED }

    private static Await await(CompletableFuture<Entry> f, Duration max) {
        try {
            f.get(max.toNanos(), TimeUnit.NANOSECONDS);
            return Await.DONE;
        } catch (TimeoutException e) {
            return Await.TIMEOUT;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Await.INTERRUPTED;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Error err) {
                throw err;
            }
            return Await.DONE; // the entry map holds whatever state is left
        }
    }
}
