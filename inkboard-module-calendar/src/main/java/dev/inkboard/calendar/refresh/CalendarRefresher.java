package dev.inkboard.calendar.refresh;

import dev.inkboard.calendar.cache.CalendarStore;
import dev.inkboard.calendar.cache.FetchState;
import dev.inkboard.calendar.cache.SubscriptionView;
import dev.inkboard.calendar.http.CalendarFetchException;
import dev.inkboard.calendar.http.CalendarHttp;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.PayloadDocument;
import dev.inkboard.calendar.subscription.Subscription;
import dev.inkboard.calendar.subscription.SubscriptionService;
import dev.inkboard.spi.InkboardStarted;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.status.DataSourceStatus;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import jakarta.enterprise.concurrent.ManagedScheduledExecutorService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Keeps the event cache of all enabled subscriptions current.
 *
 * <ul>
 *   <li>A tick on the container's {@link ManagedScheduledExecutorService} every {@value #TICK_SECONDS} s
 *       (first one {@value #FIRST_TICK_SECONDS} s after the start) refreshes each enabled subscription
 *       whose interval is over; after a failure it retries sooner (5, 10, 20 ... minutes, at most the
 *       interval).</li>
 *   <li>When the day changes (or the calendar time zone), the stored documents are expanded again for the
 *       new window without any network access, also for subscriptions that currently fail.</li>
 *   <li>Network work happens outside every lock a render takes: the fetch and the expansion run first,
 *       the result is stored in one short transaction. Widgets read the stored events and never wait.</li>
 *   <li>One refresh per subscription at a time (a lock per subscription), and one expansion in the
 *       whole application at a time ({@link ParseGate}, bounded wait).</li>
 *   <li>The tick does not fetch itself: it hands due subscriptions to the executor, at most
 *       {@value #MAX_PARALLEL_FETCHES} at a time, healthy ones before failing ones, so a stalled source
 *       (up to the 30 s fetch deadline) never delays the others by more than one slot.</li>
 *   <li>"Refresh now" and "refresh soon" are coalesced: per subscription at most one refresh runs and at
 *       most one more waits; further requests join the waiting one. The request thread waits at most
 *       {@value #REQUEST_WAIT_SECONDS} s for its result and answers {@code BUSY} otherwise (the refresh
 *       goes on in the background).</li>
 *   <li>A busy parse gate is not a failure of the source: it neither shows an error nor adds to the
 *       backoff; the next tick simply tries again.</li>
 * </ul>
 * Outcomes go to the fetch state in the database (subscriptions page) and to the core's
 * {@link DataSourceStatus} (status page).
 */
@ApplicationScoped
public class CalendarRefresher {

    static final long TICK_SECONDS = 60;
    static final long FIRST_TICK_SECONDS = 10;
    static final long MANUAL_LOCK_WAIT_SECONDS = 45;
    /** How long a request thread waits for a coalesced refresh. */
    static final long REQUEST_WAIT_SECONDS = 40;
    /** Network fetches the tick runs at the same time. */
    static final int MAX_PARALLEL_FETCHES = 3;
    /** First retry delay after a failure; doubles with every further failure, capped at the interval. */
    static final Duration FIRST_RETRY = Duration.ofMinutes(5);

    private static final Logger LOG = LogManager.getLogger(CalendarRefresher.class);

    /** Result of one refresh, for the admin API. */
    public enum Result {
        /** New data stored. */
        UPDATED,
        /** The source confirmed the stored data (304), or the stored data was re-expanded. */
        UNCHANGED,
        /** The fetch failed; the stored data (if any) stays and is shown with a stale marker. */
        FAILED,
        /** Another refresh of this subscription or a parse elsewhere took too long. */
        BUSY,
        /** Subscription deleted, changed or disabled meanwhile. */
        SKIPPED
    }

    @Inject
    private SubscriptionService subscriptions;

    @Inject
    private CalendarStore store;

    @Inject
    private CalendarHttp http;

    @Inject
    private ParseGate gate;

    @Inject
    private CalendarSettings settings;

    @Inject
    private DataSourceStatus status;

    @Inject
    private Clock clock;

    @Resource
    private ManagedScheduledExecutorService executor;

    private final ConcurrentMap<Long, ReentrantLock> locks = new ConcurrentHashMap<>();
    /** Requested refreshes that have not started yet (one per subscription; later requests join it). */
    private final ConcurrentMap<Long, CompletableFuture<Result>> queued = new ConcurrentHashMap<>();
    /** Subscriptions the tick handed to the executor and that have not finished. */
    private final Set<Long> tickRunning = ConcurrentHashMap.newKeySet();
    private volatile ScheduledFuture<?> tick;
    /** How long a refresh waits for the parse gate ({@link ParseGate#REFRESH_WAIT}; shorter in tests). */
    private volatile Duration refreshGateWait = ParseGate.REFRESH_WAIT;

    /** Tests: a short wait for the parse gate. */
    void refreshGateWait(Duration wait) {
        this.refreshGateWait = wait;
    }

    /**
     * Starts the tick once the migrations have run. Idempotent (the core fires the event once per deployment;
     * a second event must still not schedule a second tick).
     */
    synchronized void start(@Observes InkboardStarted event) {
        if (tick != null) {
            LOG.debug("Calendar refresh already scheduled");
            return;
        }
        try {
            seedStatus();
        } catch (RuntimeException e) {
            LOG.warn("Calendar status could not be read at startup: {}", e.toString());
        }
        tick = executor.scheduleWithFixedDelay(this::tick, FIRST_TICK_SECONDS, TICK_SECONDS, TimeUnit.SECONDS);
        LOG.info("Calendar refresh scheduled every {} s", TICK_SECONDS);
    }

    @PreDestroy
    void stop() {
        ScheduledFuture<?> running = tick;
        if (running != null) {
            running.cancel(false);
        }
    }

    /** One pass over all subscriptions. Never throws (a failing tick would stop the schedule). */
    void tick() {
        try {
            Instant now = clock.instant();
            ExpansionWindow window = settings.window(now);
            List<SubscriptionView> due = new ArrayList<>();
            for (SubscriptionView view : store.subscriptions()) {
                if (!view.enabled()) {
                    continue;
                }
                status.recordNextAttempt(view.sourceId(), nextAttempt(view.state(), view.refreshMinutes(), now));
                if (due(view.state(), view.refreshMinutes(), now)) {
                    due.add(view);
                } else if (view.state().hasData() && !window.equals(view.state().window())) {
                    reexpand(view.id(), Duration.ZERO);
                }
            }
            // healthy sources first, then failing ones by fewest failures: a stalled source cannot starve them
            due.sort(Comparator.comparingInt((SubscriptionView view) -> view.state().failing()
                    ? view.state().consecutiveFailures() : 0).thenComparingLong(SubscriptionView::id));
            for (SubscriptionView view : due) {
                if (tickRunning.size() >= MAX_PARALLEL_FETCHES) {
                    break; // the rest is still due at the next tick
                }
                if (queued.containsKey(view.id()) || !tickRunning.add(view.id())) {
                    continue;
                }
                try {
                    executor.execute(() -> {
                        try {
                            refresh(view.id(), Duration.ZERO);
                        } catch (RuntimeException e) {
                            LOG.error("Calendar refresh of subscription {} failed", view.id(), e);
                        } finally {
                            tickRunning.remove(view.id());
                        }
                    });
                } catch (RuntimeException e) {
                    tickRunning.remove(view.id());
                    LOG.warn("Calendar refresh of subscription {} could not be started: {}", view.id(), e.toString());
                }
            }
        } catch (RuntimeException | Error e) {
            LOG.error("Calendar refresh tick failed", e);
        }
    }

    /** Waits until no refresh started by the tick or requested is pending (tests); false on timeout. */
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

    /**
     * "Refresh now" of the admin API: joins a waiting refresh of the subscription or queues one, and waits
     * at most {@value #REQUEST_WAIT_SECONDS} s for it ({@code BUSY} after that; it goes on in the background).
     */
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
            LOG.error("Calendar refresh of subscription {} failed", subscriptionId, e.getCause());
            return Result.FAILED;
        }
    }

    /** The waiting refresh of a subscription, queued on the executor if there is none. */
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
            LOG.warn("Calendar refresh of subscription {} could not be queued: {}", subscriptionId, e.toString());
            created.complete(Result.BUSY);
        }
        return created;
    }

    /** Forgets everything in memory about a deleted subscription. */
    public void forget(long subscriptionId) {
        locks.remove(subscriptionId);
        status.remove(Subscription.sourceId(subscriptionId));
    }

    /**
     * A subscription was disabled: it is no longer fetched, so its status-page entry (possibly a stale error)
     * would never change again; it is removed and comes back with the first fetch after enabling it.
     */
    public void disabled(long subscriptionId) {
        status.remove(Subscription.sourceId(subscriptionId));
    }

    /**
     * Whether a subscription should be fetched now: never tried, interval over, or the retry delay after
     * a failure over. A last attempt in the future (clock set back) counts as due.
     */
    static boolean due(FetchState state, int refreshMinutes, Instant now) {
        return !nextAttempt(state, refreshMinutes, now).isAfter(now);
    }

    /**
     * When a subscription is fetched next at the earliest (the same rule as {@link #due}): {@code now} if it was
     * never tried or the last attempt lies in the future, else the last attempt plus the interval, or plus the
     * retry delay after a failure (5, 10, 20 ... minutes, at most the interval). For the status page.
     */
    static Instant nextAttempt(FetchState state, int refreshMinutes, Instant now) {
        if (state.lastAttempt() == null || state.lastAttempt().isAfter(now)) {
            return now;
        }
        Duration interval = Duration.ofMinutes(refreshMinutes);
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
                    nextAttempt(store.state(subscription.id()), subscription.refreshMinutes(), clock.instant()));
        } catch (RuntimeException e) {
            LOG.debug("Next fetch of calendar subscription {} not reported: {}", subscription.id(), e.toString());
        }
    }

    Result refresh(long subscriptionId, Duration lockWait) {
        return refresh(subscriptionId, lockWait, () -> { });
    }

    /** @param started runs once the lock is held, before anything is read (ends the coalescing window) */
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
        ExpansionWindow window = settings.window(now);
        FetchState state = store.state(subscription.id());
        LocalizedText label = LocalizedText.same(subscription.name());
        CalendarFetcher.Outcome outcome;
        try {
            boolean conditional = state.hasData();
            outcome = new CalendarFetcher(http, clock).fetch(subscription.kind(), subscription.url(),
                    subscription.credentials(), window, conditional ? state.etag() : null,
                    conditional ? state.lastModified() : null);
        } catch (CalendarFetchException e) {
            fail(subscription, e.failure().name(), e.getMessage(), now, label);
            reexpandStored(subscription.id(), subscription.fetchRevision(), state, window, Duration.ZERO);
            return Result.FAILED;
        } catch (RuntimeException e) {
            LOG.error("Calendar fetch of subscription {} failed unexpectedly", subscription.id(), e);
            fail(subscription, "INTERNAL", "Unexpected error (" + e.getClass().getSimpleName() + ")", now, label);
            return Result.FAILED;
        }
        try {
            if (outcome instanceof CalendarFetcher.Fetched fetched) {
                CalendarSnapshot snapshot = gate.run(refreshGateWait, () -> CalendarFetcher.expand(
                        Long.toString(subscription.id()), fetched.documents(), fetched.etag(), fetched.fetchedAt(),
                        window, fetched.skipped()));
                boolean stored = store.storeFetched(subscription.id(), subscription.fetchRevision(),
                        fetched.documents(), subscription.kind() == dev.inkboard.calendar.subscription.SubscriptionKind.CALDAV,
                        snapshot, fetched.etag(), fetched.lastModified(), now);
                if (!stored) {
                    return Result.SKIPPED;
                }
                status.recordSuccess(subscription.sourceId(), label, now);
                reportNext(subscription);
                LOG.debug("Calendar subscription {} refreshed: {} events, {} problems", subscription.id(),
                        snapshot.events().size(), snapshot.problems().size());
                return Result.UPDATED;
            }
            CalendarFetcher.NotModified unchanged = (CalendarFetcher.NotModified) outcome;
            if (!window.equals(state.window())) {
                List<PayloadDocument> documents = store.documents(subscription.id());
                CalendarSnapshot snapshot = gate.run(refreshGateWait, () -> CalendarFetcher.expand(
                        Long.toString(subscription.id()), documents, unchanged.etag(), state.dataFetchedAt(), window,
                        List.of()));
                if (!store.storeExpanded(subscription.id(), subscription.fetchRevision(), snapshot, null)) {
                    return Result.SKIPPED;
                }
            }
            if (!store.recordUnchanged(subscription.id(), subscription.fetchRevision(), unchanged.etag(),
                    unchanged.lastModified(), now)) {
                return Result.SKIPPED;
            }
            status.recordSuccess(subscription.sourceId(), label, now);
            reportNext(subscription);
            return Result.UNCHANGED;
        } catch (ParseGate.BusyException e) {
            // not the source's fault: no error, no backoff; the next tick tries again
            LOG.debug("Calendar subscription {}: parse gate busy, retry at the next tick", subscription.id());
            return Result.BUSY;
        } catch (RuntimeException e) {
            LOG.error("Calendar data of subscription {} could not be processed", subscription.id(), e);
            fail(subscription, "INTERNAL", "Unexpected error (" + e.getClass().getSimpleName() + ")", now, label);
            return Result.FAILED;
        }
    }

    private void fail(Subscription subscription, String code, String message, Instant now, LocalizedText label) {
        if (!store.recordFailure(subscription.id(), subscription.fetchRevision(), code, message, now)) {
            return; // the source changed meanwhile: this failure is not the new source's
        }
        status.recordFailure(subscription.sourceId(), label, now,
                dev.inkboard.calendar.widget.CalendarMessages.failure(code), message);
        reportNext(subscription);
        LOG.info("Calendar subscription {} ({}) failed: {} {}", subscription.id(), subscription.name(), code, message);
    }

    /** Expands the stored documents for the current window again (no network). */
    Result reexpand(long subscriptionId, Duration lockWait) {
        ReentrantLock lock = locks.computeIfAbsent(subscriptionId, id -> new ReentrantLock());
        if (!tryLock(lock, lockWait)) {
            return Result.BUSY;
        }
        try {
            Optional<SubscriptionView> view = store.subscriptions().stream()
                    .filter(candidate -> candidate.id() == subscriptionId).findFirst();
            if (view.isEmpty()) {
                return Result.SKIPPED;
            }
            return reexpandStored(subscriptionId, view.get().fetchRevision(), view.get().state(),
                    settings.window(clock.instant()), refreshGateWait);
        } finally {
            lock.unlock();
        }
    }

    private Result reexpandStored(long subscriptionId, int revision, FetchState state, ExpansionWindow window,
            Duration gateWait) {
        if (!state.hasData() || window.equals(state.window())) {
            return Result.SKIPPED;
        }
        try {
            List<PayloadDocument> documents = store.documents(subscriptionId);
            CalendarSnapshot snapshot = gate.run(gateWait.isZero() ? refreshGateWait : gateWait,
                    () -> CalendarFetcher.expand(Long.toString(subscriptionId), documents, state.etag(),
                            state.dataFetchedAt(), window, List.of()));
            return store.storeExpanded(subscriptionId, revision, snapshot, null) ? Result.UNCHANGED : Result.SKIPPED;
        } catch (ParseGate.BusyException e) {
            return Result.BUSY;
        } catch (RuntimeException e) {
            LOG.error("Stored calendar data of subscription {} could not be expanded again", subscriptionId, e);
            return Result.FAILED;
        }
    }

    /** The status page shows the persisted outcome of the last fetches right after a restart. */
    private void seedStatus() {
        for (SubscriptionView view : store.subscriptions()) {
            if (!view.enabled()) {
                // not fetched: an entry would stay unchanged forever (see disabled())
                continue;
            }
            LocalizedText label = LocalizedText.same(view.name());
            FetchState state = view.state();
            if (state.lastSuccess() != null) {
                status.recordSuccess(view.sourceId(), label, state.lastSuccess());
            }
            if (state.lastFailure() != null && state.lastError() != null) {
                status.recordFailure(view.sourceId(), label, state.lastFailure(),
                        dev.inkboard.calendar.widget.CalendarMessages.failure(state.lastErrorCode()), state.lastError());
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
