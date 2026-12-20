package dev.inkboard.waste.refresh;

import dev.inkboard.spi.InkboardStarted;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.status.DataSourceStatus;
import dev.inkboard.waste.http.IcsFetcher;
import dev.inkboard.waste.http.WasteFetchException;
import dev.inkboard.waste.http.WasteHttp;
import dev.inkboard.waste.ical.IcsParseException;
import dev.inkboard.waste.ical.ParsedFeed;
import dev.inkboard.waste.ical.PickupExpander;
import dev.inkboard.waste.store.FetchState;
import dev.inkboard.waste.store.SubscriptionView;
import dev.inkboard.waste.store.WasteStore;
import dev.inkboard.waste.subscription.Subscription;
import dev.inkboard.waste.subscription.SubscriptionService;
import dev.inkboard.waste.widget.WasteMessages;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import jakarta.enterprise.concurrent.ManagedScheduledExecutorService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Keeps the pickup cache of all enabled waste calendar subscriptions current (same design as the calendar module's
 * refresher, which this module cannot depend on).
 *
 * <ul>
 *   <li>A tick on the container's {@link ManagedScheduledExecutorService} every {@value #TICK_SECONDS} s refreshes
 *       each enabled subscription whose interval (default a day) is over; after a failure it retries sooner (15, 30,
 *       60 ... minutes, at most the interval).</li>
 *   <li>When the stored window drifted by {@value #REEXPAND_DRIFT_DAYS} days or more, or the module's zone changed,
 *       the stored document is expanded again without any network access (also for failing sources).</li>
 *   <li>Network work and expansion happen outside every lock a render takes; the result is stored in one short
 *       transaction. Widgets read the stored pickups and never wait.</li>
 *   <li>One refresh per subscription at a time, one expansion in the application at a time ({@link ParseGate}).</li>
 *   <li>"Refresh now" is coalesced per subscription; the request thread waits at most
 *       {@value #REQUEST_WAIT_SECONDS} s ({@code BUSY} after that, the refresh goes on).</li>
 * </ul>
 * The module never asks the Kindle to refresh more often: pickups change at most daily.
 */
@ApplicationScoped
public class WasteRefresher {

    static final long TICK_SECONDS = 300;
    static final long FIRST_TICK_SECONDS = 20;
    static final long MANUAL_LOCK_WAIT_SECONDS = 45;
    static final long REQUEST_WAIT_SECONDS = 40;
    static final int MAX_PARALLEL_FETCHES = 2;
    static final Duration FIRST_RETRY = Duration.ofMinutes(15);
    /** Re-expansion of the stored document once the window start moved this many days. */
    static final int REEXPAND_DRIFT_DAYS = 7;

    private static final Logger LOG = LogManager.getLogger(WasteRefresher.class);

    /** Result of one refresh, for the admin API. */
    public enum Result {
        /** New data stored. */
        UPDATED,
        /** The source confirmed the stored data (304). */
        UNCHANGED,
        /** The fetch failed; stored pickups stay. */
        FAILED,
        /** Another refresh of this subscription or an expansion elsewhere took too long. */
        BUSY,
        /** Subscription deleted or changed meanwhile. */
        SKIPPED
    }

    @Inject
    private SubscriptionService subscriptions;

    @Inject
    private WasteStore store;

    @Inject
    private WasteHttp http;

    @Inject
    private ParseGate gate;

    @Inject
    private WasteSettings settings;

    @Inject
    private DataSourceStatus status;

    @Inject
    private Clock clock;

    @Resource
    private ManagedScheduledExecutorService executor;

    private final ConcurrentMap<Long, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final ConcurrentMap<Long, CompletableFuture<Result>> queued = new ConcurrentHashMap<>();
    private final Set<Long> tickRunning = ConcurrentHashMap.newKeySet();
    private volatile ScheduledFuture<?> tick;
    private volatile Duration gateWait = ParseGate.REFRESH_WAIT;
    private volatile Duration fetchTimeout = IcsFetcher.TIMEOUT;

    /** Tests: a short wait for the parse gate. */
    void gateWait(Duration wait) {
        this.gateWait = wait;
    }

    /** Tests: a short fetch deadline. */
    void fetchTimeout(Duration timeout) {
        this.fetchTimeout = timeout;
    }

    /** Starts the tick once the migrations have run. Idempotent. */
    synchronized void start(@Observes InkboardStarted event) {
        if (tick != null) {
            return;
        }
        try {
            seedStatus();
        } catch (RuntimeException e) {
            LOG.warn("Waste calendar status could not be read at startup: {}", e.toString());
        }
        tick = executor.scheduleWithFixedDelay(this::tick, FIRST_TICK_SECONDS, TICK_SECONDS, TimeUnit.SECONDS);
        LOG.info("Waste calendar refresh scheduled every {} s", TICK_SECONDS);
    }

    @PreDestroy
    void stop() {
        ScheduledFuture<?> running = tick;
        if (running != null) {
            running.cancel(false);
        }
    }

    /** One pass over all subscriptions. Never throws. */
    void tick() {
        try {
            Instant now = clock.instant();
            ZoneId zone = settings.zone();
            WasteSettings.Window window = WasteSettings.window(now, zone);
            List<SubscriptionView> due = new ArrayList<>();
            for (SubscriptionView view : store.subscriptions()) {
                if (!view.enabled()) {
                    continue;
                }
                status.recordNextAttempt(view.sourceId(), nextAttempt(view.state(), view.refreshHours(), now));
                if (due(view.state(), view.refreshHours(), now)) {
                    due.add(view);
                } else if (needsReexpansion(view.state(), window, zone)) {
                    reexpand(view.id(), Duration.ZERO);
                }
            }
            due.sort(Comparator.comparingInt((SubscriptionView view) -> view.state().failing()
                    ? view.state().consecutiveFailures() : 0).thenComparingLong(SubscriptionView::id));
            for (SubscriptionView view : due) {
                if (tickRunning.size() >= MAX_PARALLEL_FETCHES) {
                    break;
                }
                if (queued.containsKey(view.id()) || !tickRunning.add(view.id())) {
                    continue;
                }
                try {
                    executor.execute(() -> {
                        try {
                            refresh(view.id(), Duration.ZERO, () -> { });
                        } catch (RuntimeException e) {
                            LOG.error("Waste calendar refresh of subscription {} failed", view.id(), e);
                        } finally {
                            tickRunning.remove(view.id());
                        }
                    });
                } catch (RuntimeException e) {
                    tickRunning.remove(view.id());
                    LOG.warn("Waste calendar refresh of subscription {} could not be started: {}", view.id(),
                            e.toString());
                }
            }
        } catch (RuntimeException | Error e) {
            LOG.error("Waste calendar refresh tick failed", e);
        }
    }

    /** Waits until no refresh is pending (tests); false on timeout. */
    boolean awaitIdle(Duration timeout) throws InterruptedException {
        long end = System.nanoTime() + timeout.toNanos();
        while (!tickRunning.isEmpty() || !queued.isEmpty()
                || locks.values().stream().anyMatch(ReentrantLock::isLocked)) {
            if (System.nanoTime() - end > 0) {
                return false;
            }
            Thread.sleep(10);
        }
        return true;
    }

    /** Refresh in the background as soon as possible (after create or a source change). */
    public void refreshSoon(long subscriptionId) {
        request(subscriptionId);
    }

    /** "Refresh now": waits at most {@value #REQUEST_WAIT_SECONDS} s. */
    public Result refreshNow(long subscriptionId) {
        return refreshNow(subscriptionId, Duration.ofSeconds(REQUEST_WAIT_SECONDS));
    }

    Result refreshNow(long subscriptionId, Duration wait) {
        CompletableFuture<Result> result = request(subscriptionId);
        try {
            return result.get(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.BUSY;
        } catch (TimeoutException e) {
            return Result.BUSY;
        } catch (ExecutionException e) {
            LOG.error("Waste calendar refresh of subscription {} failed", subscriptionId, e.getCause());
            return Result.FAILED;
        }
    }

    private CompletableFuture<Result> request(long subscriptionId) {
        CompletableFuture<Result> created = new CompletableFuture<>();
        CompletableFuture<Result> existing = queued.putIfAbsent(subscriptionId, created);
        if (existing != null) {
            return existing;
        }
        try {
            executor.execute(() -> {
                try {
                    created.complete(refresh(subscriptionId, Duration.ofSeconds(MANUAL_LOCK_WAIT_SECONDS),
                            () -> queued.remove(subscriptionId, created)));
                } catch (RuntimeException | Error e) {
                    created.completeExceptionally(e);
                } finally {
                    queued.remove(subscriptionId, created);
                }
            });
        } catch (RuntimeException e) {
            queued.remove(subscriptionId, created);
            LOG.warn("Waste calendar refresh of subscription {} could not be queued: {}", subscriptionId,
                    e.toString());
            created.complete(Result.BUSY);
        }
        return created;
    }

    /** Forgets everything in memory about a deleted subscription. */
    public void forget(long subscriptionId) {
        locks.remove(subscriptionId);
        status.remove(Subscription.sourceId(subscriptionId));
    }

    /** A disabled subscription is not fetched: its status-page entry would never change again. */
    public void disabled(long subscriptionId) {
        status.remove(Subscription.sourceId(subscriptionId));
    }

    /** Never tried, interval over, or the retry delay after a failure over (a future attempt counts as due). */
    static boolean due(FetchState state, int refreshHours, Instant now) {
        return !nextAttempt(state, refreshHours, now).isAfter(now);
    }

    /**
     * When a subscription is fetched next at the earliest (the rule of {@link #due}): {@code now} if never tried or
     * the last attempt lies in the future, else the last attempt plus the interval or the retry delay. Status page.
     */
    static Instant nextAttempt(FetchState state, int refreshHours, Instant now) {
        if (state.lastAttempt() == null || state.lastAttempt().isAfter(now)) {
            return now;
        }
        return nextAttempt(state, refreshHours);
    }

    /**
     * When a subscription becomes due again: the last attempt plus the interval, or after a failure plus the retry
     * delay (15, 30, 60 ... minutes, at most the interval). {@code null} when it was never tried (due at once). The
     * fetch itself runs at the first scheduler tick after this instant (every {@value #TICK_SECONDS} s). Shown in
     * the web UI as "next refresh".
     */
    public static Instant nextAttempt(FetchState state, int refreshHours) {
        if (state.lastAttempt() == null) {
            return null;
        }
        Duration interval = Duration.ofHours(refreshHours);
        Duration wait = interval;
        if (state.failing()) {
            int failures = Math.max(1, Math.min(state.consecutiveFailures(), 10));
            Duration retry = FIRST_RETRY.multipliedBy(1L << (failures - 1));
            wait = retry.compareTo(interval) < 0 ? retry : interval;
        }
        return state.lastAttempt().plus(wait);
    }

    /** Tells the status page when the subscription is fetched next (after a fetch, from the stored state). */
    private void reportNext(Subscription subscription) {
        try {
            status.recordNextAttempt(subscription.sourceId(),
                    nextAttempt(store.state(subscription.id()), subscription.refreshHours(), clock.instant()));
        } catch (RuntimeException e) {
            LOG.debug("Next fetch of waste subscription {} not reported: {}", subscription.id(), e.toString());
        }
    }

    /** Stored data whose window start drifted by a week or more, or that was expanded in another zone. */
    static boolean needsReexpansion(FetchState state, WasteSettings.Window window, ZoneId zone) {
        if (!state.hasData()) {
            return false;
        }
        if (state.windowFrom() == null || !zone.getId().equals(state.windowZone())) {
            return true;
        }
        return Math.abs(ChronoUnit.DAYS.between(state.windowFrom(), window.from())) >= REEXPAND_DRIFT_DAYS;
    }

    private Result refresh(long subscriptionId, Duration lockWait, Runnable started) {
        ReentrantLock lock = locks.computeIfAbsent(subscriptionId, id -> new ReentrantLock());
        if (!tryLock(lock, lockWait)) {
            return Result.BUSY;
        }
        try {
            started.run();
            Optional<Subscription> found = subscriptions.find(subscriptionId);
            if (found.isEmpty()) {
                return Result.SKIPPED;
            }
            return refresh(found.get());
        } finally {
            lock.unlock();
        }
    }

    private Result refresh(Subscription subscription) {
        Instant now = clock.instant();
        ZoneId zone = settings.zone();
        WasteSettings.Window window = WasteSettings.window(now, zone);
        FetchState state = store.state(subscription.id());
        LocalizedText label = LocalizedText.same(subscription.name());
        IcsFetcher.Result fetched;
        try {
            boolean conditional = state.hasData();
            fetched = new IcsFetcher(http, fetchTimeout).fetch(subscription.url(), subscription.credentials(),
                    conditional ? state.etag() : null, conditional ? state.lastModified() : null);
        } catch (WasteFetchException e) {
            fail(subscription, e.failure().name(), e.getMessage(), now, label);
            return Result.FAILED;
        } catch (RuntimeException e) {
            LOG.error("Waste calendar fetch of subscription {} failed unexpectedly", subscription.id(), e);
            fail(subscription, "INTERNAL", "Unexpected error (" + e.getClass().getSimpleName() + ")", now, label);
            return Result.FAILED;
        }
        try {
            if (fetched instanceof IcsFetcher.Modified modified) {
                ParsedFeed feed;
                try {
                    feed = expand(modified.text(), window, zone);
                } catch (IcsParseException e) {
                    fail(subscription, "INVALID_RESPONSE", "Not a usable iCalendar file: " + e.getMessage(), now,
                            label);
                    return Result.FAILED;
                }
                if (feed.eventCount() == 0 && state.hasData() && state.eventCount() > 0) {
                    // a municipal export that briefly answers with an empty calendar (maintenance, year switch)
                    // must not wipe the known pickups: keep them and report the answer as suspicious
                    fail(subscription, "EMPTY_FEED", "The calendar came back without any event (before: "
                            + state.eventCount() + "); the previous pickups are kept", now, label);
                    return Result.FAILED;
                }
                if (!store.storeFetched(subscription.id(), subscription.fetchRevision(), modified.text(), feed, zone,
                        modified.etag(), modified.lastModified(), now)) {
                    return Result.SKIPPED;
                }
                status.recordSuccess(subscription.sourceId(), label, now);
                reportNext(subscription);
                LOG.debug("Waste subscription {} refreshed: {} pickups, {} problems", subscription.id(),
                        feed.pickups().size(), feed.problems().size());
                return Result.UPDATED;
            }
            IcsFetcher.NotModified unchanged = (IcsFetcher.NotModified) fetched;
            ParsedFeed feed = null;
            if (needsReexpansion(state, window, zone)) {
                feed = expandStored(subscription.id(), window, zone);
            }
            if (!store.storeUnchanged(subscription.id(), subscription.fetchRevision(), feed, zone, unchanged.etag(),
                    unchanged.lastModified(), now)) {
                return Result.SKIPPED;
            }
            status.recordSuccess(subscription.sourceId(), label, now);
            reportNext(subscription);
            return Result.UNCHANGED;
        } catch (ParseGate.BusyException e) {
            LOG.debug("Waste subscription {}: parse gate busy, retry at the next tick", subscription.id());
            return Result.BUSY;
        } catch (RuntimeException e) {
            LOG.error("Waste calendar data of subscription {} could not be processed", subscription.id(), e);
            fail(subscription, "INTERNAL", "Unexpected error (" + e.getClass().getSimpleName() + ")", now, label);
            return Result.FAILED;
        }
    }

    /** Expands a document inside the parse gate. */
    private ParsedFeed expand(String text, WasteSettings.Window window, ZoneId zone) throws IcsParseException {
        IcsParseException[] failure = new IcsParseException[1];
        ParsedFeed feed = gate.run(gateWait, () -> {
            try {
                return PickupExpander.parse(text, window.from(), window.to(), zone);
            } catch (IcsParseException e) {
                failure[0] = e;
                return null;
            }
        });
        if (failure[0] != null) {
            throw failure[0];
        }
        return feed;
    }

    /** The stored document expanded for the window, or {@code null} if there is none or it cannot be parsed. */
    private ParsedFeed expandStored(long subscriptionId, WasteSettings.Window window, ZoneId zone) {
        Optional<String> document = store.document(subscriptionId);
        if (document.isEmpty()) {
            return null;
        }
        try {
            return expand(document.get(), window, zone);
        } catch (IcsParseException e) {
            LOG.warn("Stored waste calendar of subscription {} cannot be parsed again: {}", subscriptionId,
                    e.getMessage());
            return null;
        }
    }

    private void fail(Subscription subscription, String code, String message, Instant now, LocalizedText label) {
        if (!store.recordFailure(subscription.id(), subscription.fetchRevision(), code, message, now)) {
            return;
        }
        status.recordFailure(subscription.sourceId(), label, now, WasteMessages.failure(code), message);
        reportNext(subscription);
        LOG.info("Waste subscription {} ({}) failed: {} {}", subscription.id(), subscription.name(), code, message);
    }

    /** Expands the stored document for the current window and zone again (no network). */
    Result reexpand(long subscriptionId, Duration lockWait) {
        ReentrantLock lock = locks.computeIfAbsent(subscriptionId, id -> new ReentrantLock());
        if (!tryLock(lock, lockWait)) {
            return Result.BUSY;
        }
        try {
            Optional<SubscriptionView> view = store.subscriptions().stream()
                    .filter(candidate -> candidate.id() == subscriptionId).findFirst();
            if (view.isEmpty() || !view.get().state().hasData()) {
                return Result.SKIPPED;
            }
            ZoneId zone = settings.zone();
            WasteSettings.Window window = WasteSettings.window(clock.instant(), zone);
            ParsedFeed feed = expandStored(subscriptionId, window, zone);
            if (feed == null) {
                return Result.SKIPPED;
            }
            return store.storeExpanded(subscriptionId, view.get().fetchRevision(), feed, zone) ? Result.UNCHANGED
                    : Result.SKIPPED;
        } catch (ParseGate.BusyException e) {
            return Result.BUSY;
        } catch (RuntimeException e) {
            LOG.error("Stored waste calendar of subscription {} could not be expanded again", subscriptionId, e);
            return Result.FAILED;
        } finally {
            lock.unlock();
        }
    }

    /** Re-expands every subscription with data (after the module's zone changed), in the background. */
    public void reexpandAll() {
        for (SubscriptionView view : store.subscriptions()) {
            if (view.state().hasData()) {
                try {
                    executor.execute(() -> reexpand(view.id(), Duration.ofSeconds(MANUAL_LOCK_WAIT_SECONDS)));
                } catch (RuntimeException e) {
                    LOG.warn("Waste re-expansion of subscription {} could not be queued: {}", view.id(),
                            e.toString());
                }
            }
        }
    }

    private void seedStatus() {
        for (SubscriptionView view : store.subscriptions()) {
            if (!view.enabled()) {
                continue;
            }
            LocalizedText label = LocalizedText.same(view.name());
            FetchState state = view.state();
            if (state.lastSuccess() != null) {
                status.recordSuccess(view.sourceId(), label, state.lastSuccess());
            }
            if (state.lastFailure() != null && state.lastError() != null) {
                status.recordFailure(view.sourceId(), label, state.lastFailure(),
                        WasteMessages.failure(state.lastErrorCode()), state.lastError());
            }
        }
    }

    private static boolean tryLock(ReentrantLock lock, Duration wait) {
        try {
            return wait.isZero() ? lock.tryLock() : lock.tryLock(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
