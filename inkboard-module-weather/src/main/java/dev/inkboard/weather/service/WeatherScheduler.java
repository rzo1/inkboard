package dev.inkboard.weather.service;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.status.DataSourceStatus;
import dev.inkboard.spi.target.TargetDirectory;
import dev.inkboard.spi.target.TargetInfo;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.WeatherFailure;
import dev.inkboard.weather.station.Station;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import jakarta.enterprise.concurrent.ManagedScheduledExecutorService;
import jakarta.enterprise.context.ApplicationScoped;
import dev.inkboard.spi.InkboardStarted;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The only place where the weather module talks to DWD: a background task on TomEE's
 * {@link ManagedScheduledExecutorService} that checks every {@link WeatherConfig#tick()} (default 60 s) what is
 * due, and fetches only then:
 * <ol>
 *   <li>the station catalog (cache file on first use, download weekly or when missing),</li>
 *   <li>the overrides of deleted targets are removed,</li>
 *   <li>for every station a target uses (override, else nearest to its location):
 *       {@code ForecastCache.refreshIfDue}, i.e. hourly per {@code RefreshPolicy} (conditional GET, mostly
 *       HTTP 304), 15 minutes after a failure,</li>
 *   <li>the outcome goes to the status page ({@link DataSourceStatus}, one source per station).</li>
 * </ol>
 * Rendering never calls into this class; widgets read the cache only.
 *
 * <p>Ticks never overlap (fixed delay, and {@link #tick} holds the tick lock); an admin "refresh now"
 * ({@link #requestRefresh()}) runs as an extra task on the same executor, so the HTTP request that asked for it
 * returns at once. At most one forced refresh is pending: further requests while one waits are merged into it.
 *
 * <p>Shutdown ({@link #stop()}) never takes the tick lock: it marks the scheduler stopped, cancels the periodic
 * and the pending forced task, then closes the HTTP client ({@link WeatherHttp#close()}), which aborts an
 * exchange that is stalled inside a tick. Order: stop scheduling, then abort the network.
 */
@ApplicationScoped
public class WeatherScheduler {

    /** Prefix of the status page ids of the stations: {@code weather.station.<ID>}. */
    public static final String SOURCE_PREFIX = "weather.station.";

    /** A burst of "refresh now" requests (several clicks, an override plus a click) becomes one round. */
    static final java.time.Duration FORCE_DEBOUNCE = java.time.Duration.ofMillis(200);

    private static final System.Logger LOG = System.getLogger(WeatherScheduler.class.getName());

    @Resource
    private ManagedScheduledExecutorService executor;

    @Inject
    private WeatherConfig config;

    @Inject
    private StationService stations;

    @Inject
    private ForecastService forecasts;

    @Inject
    private StationAssignments assignments;

    @Inject
    private TargetDirectory targets;

    @Inject
    private DataSourceStatus status;

    @Inject
    private WeatherHttp http;

    private final Object lifecycle = new Object();
    private final ReentrantLock tickLock = new ReentrantLock();
    private final AtomicBoolean forcePending = new AtomicBoolean();
    /** Number of "refresh now" requests so far, and the highest one a forced round has covered. */
    private final AtomicLong forceRequests = new AtomicLong();
    private long forceServed; // guarded by tickLock
    private volatile boolean stopped;
    private ScheduledFuture<?> ticking;
    private volatile java.util.concurrent.Future<?> forced;

    /** Station id to the last attempt that was reported to the status page ({@link Instant#EPOCH}: from the file). */
    private final Map<String, Instant> reported = new ConcurrentHashMap<>();
    private final AtomicLong ticks = new AtomicLong();
    private volatile Instant lastTick;

    /**
     * Starts the ticks once the core has migrated the database ({@link InkboardStarted}; not the CDI
     * {@code @Initialized} event: when the database was not reachable at startup, the core retries in the
     * background and fires this event only once it succeeded, and nothing may touch JPA before).
     */
    void onStart(@Observes InkboardStarted event) {
        start();
    }

    public void start() {
        synchronized (lifecycle) {
            if (ticking != null || stopped) {
                return;
            }
            try {
                assignments.loadOverrides();
            } catch (RuntimeException e) {
                // e.g. migrations failed: the deployment fails anyway; the first tick tries again
                LOG.log(System.Logger.Level.WARNING, "Cannot load the weather station overrides yet: " + e);
            }
            // the last known catalog from the data dir (no network), so the first render after a restart has it
            stations.loadCached();
            ticking = executor.scheduleWithFixedDelay(this::tickSafely, config.initialDelay().toMillis(),
                    config.tick().toMillis(), TimeUnit.MILLISECONDS);
            LOG.log(System.Logger.Level.INFO, "Weather refresh scheduled every " + config.tick().toSeconds()
                    + " s (forecasts from " + config.mosmixUri("10389").getHost() + ")");
        }
    }

    /** Never waits for a running tick (see the class comment). */
    @PreDestroy
    void stop() {
        stopped = true;
        synchronized (lifecycle) {
            if (ticking != null) {
                ticking.cancel(true);
                ticking = null;
            }
        }
        java.util.concurrent.Future<?> pending = forced;
        if (pending != null) {
            pending.cancel(true);
        }
        http.close();
    }

    /**
     * Admin "refresh now": refreshes all used stations regardless of the policy, in the background. Requests that
     * arrive while one is still waiting to run are merged into it.
     */
    public void requestRefresh() {
        if (stopped) {
            return;
        }
        forceRequests.incrementAndGet();
        if (!forcePending.compareAndSet(false, true)) {
            return; // a forced round is queued and will cover this request
        }
        try {
            forced = executor.schedule(this::forcedRound, FORCE_DEBOUNCE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RuntimeException e) {
            forcePending.set(false);
            throw e;
        }
    }

    /**
     * One forced round for all requests made before it starts. The pending flag is cleared only under the tick
     * lock, so requests that arrive while an earlier round runs queue at most one more round.
     */
    private void forcedRound() {
        tickLock.lock();
        try {
            forcePending.set(false);
            long upTo = forceRequests.get();
            if (stopped || upTo <= forceServed) {
                return;
            }
            forceServed = upTo;
            tickLocked(true);
        } catch (RuntimeException | LinkageError e) {
            LOG.log(System.Logger.Level.WARNING, "Weather refresh failed", e);
        } finally {
            tickLock.unlock();
        }
    }

    /** Number of completed ticks (tests and the UI). */
    public long ticks() {
        return ticks.get();
    }

    public Instant lastTick() {
        return lastTick;
    }

    private void tickSafely() {
        try {
            tick(false);
        } catch (RuntimeException | LinkageError e) {
            // never let an exception cancel the periodic task
            LOG.log(System.Logger.Level.WARNING, "Weather refresh tick failed", e);
        }
    }

    /**
     * One round: catalog, overrides, forecasts of all used stations, status.
     *
     * @param force refresh every used station now (admin action) instead of only those that are due
     */
    public void tick(boolean force) {
        tickLock.lock();
        try {
            if (!stopped) {
                tickLocked(force);
            }
        } finally {
            tickLock.unlock();
        }
    }

    private void tickLocked(boolean force) {
        if (force && stations.catalog().isEmpty()) {
            stations.refresh();
        } else {
            stations.refreshIfDue();
        }
        List<TargetInfo> all = targets.targets();
        assignments.prune(all.stream().map(TargetInfo::id).toList(), id -> targets.target(id).isPresent());

        Map<String, Station> used = new LinkedHashMap<>();
        for (TargetInfo target : all) {
            StationAssignments.Assignment assignment =
                    assignments.resolve(target.id(), target.latitude(), target.longitude());
            if (assignment.station() != null) {
                used.putIfAbsent(assignment.station().id(), assignment.station());
            }
        }
        for (Station station : used.values()) {
            if (stopped) {
                return;
            }
            ForecastSnapshot snapshot = force ? forecasts.refresh(station) : forecasts.refreshIfDue(station);
            report(station, snapshot);
        }
        for (String stationId : Set.copyOf(reported.keySet())) {
            if (!used.containsKey(stationId)) {
                reported.remove(stationId);
                status.remove(SOURCE_PREFIX + stationId);
            }
        }
        lastTick = Instant.now();
        ticks.incrementAndGet();
    }

    /** Status page label of a station. */
    public static LocalizedText label(Station station) {
        return LocalizedText.of("Wetter " + station.name(), "Weather " + station.name());
    }

    private void report(Station station, ForecastSnapshot snapshot) {
        reportOutcome(station, snapshot);
        // after the outcome: the registry only updates entries that exist
        status.recordNextAttempt(SOURCE_PREFIX + station.id(), forecasts.nextRefresh(station));
    }

    private void reportOutcome(Station station, ForecastSnapshot snapshot) {
        String id = SOURCE_PREFIX + station.id();
        Instant attempt = snapshot.lastAttempt();
        if (attempt == null) {
            // nothing fetched since the start: data from the cache file counts as the last success
            if (snapshot.forecast().isPresent() && !reported.containsKey(station.id())) {
                status.recordSuccess(id, label(station), snapshot.forecast().get().fetchedAt());
                reported.put(station.id(), Instant.EPOCH);
            }
            return;
        }
        if (attempt.equals(reported.get(station.id()))) {
            return;
        }
        if (snapshot.lastError() == null && snapshot.forecast().isPresent()) {
            status.recordSuccess(id, label(station), snapshot.forecast().get().fetchedAt());
        } else {
            // A station that is (again) in use after its entry was removed starts a new entry: the forecast
            // still in the cache is its last success, so a failure does not read as "never fetched".
            if (!reported.containsKey(station.id()) && snapshot.forecast().isPresent()) {
                status.recordSuccess(id, label(station), snapshot.forecast().get().fetchedAt());
            }
            // a category in the UI language plus the technical detail, as the calendar module does
            WeatherFailure failure = snapshot.lastFailure() == null ? WeatherFailure.INTERNAL : snapshot.lastFailure();
            status.recordFailure(id, label(station), attempt, failure.text(),
                    snapshot.lastError() == null ? "no data" : snapshot.lastError());
        }
        reported.put(station.id(), attempt);
    }
}
