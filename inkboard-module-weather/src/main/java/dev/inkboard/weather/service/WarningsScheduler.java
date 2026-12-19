package dev.inkboard.weather.service;

import dev.inkboard.spi.InkboardStarted;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.schedule.PlacedWidget;
import dev.inkboard.spi.schedule.TargetLayouts;
import dev.inkboard.spi.status.DataSourceStatus;
import dev.inkboard.spi.target.TargetDirectory;
import dev.inkboard.spi.target.TargetInfo;
import dev.inkboard.weather.forecast.WeatherFailure;
import dev.inkboard.weather.warnings.LocationKey;
import dev.inkboard.weather.warnings.WarningsMessages;
import dev.inkboard.weather.warnings.WarningsState;
import dev.inkboard.weather.widget.WeatherWarningsWidget;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import jakarta.enterprise.concurrent.ManagedScheduledExecutorService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The only place where the DWD warnings are fetched: a background task on TomEE's
 * {@link ManagedScheduledExecutorService}, every {@link WeatherConfig#tick()} (default 60 s) it checks which
 * locations are due and fetches only those:
 * <ol>
 *   <li>locations in use: every target that has a {@code weather.warnings} widget on an enabled page
 *       ({@link TargetLayouts}) and a location; targets at the same rounded point ({@link LocationKey}) share one
 *       fetch;</li>
 *   <li>a location is due when its last attempt (after a restart: its cached data) is one interval old
 *       ({@link WarningsSettings}, 10-60 min, default 10);</li>
 *   <li>the outcome goes to the status page ({@link DataSourceStatus}, one entry per location
 *       {@code weather.warnings.<lat>_<lon>}); entries of locations no longer in use are removed.</li>
 * </ol>
 * Rendering only reads {@link #covers} (memory). Ticks never overlap; "refresh now" ({@link #requestRefresh()}) runs as an
 * extra task on the same executor (requests while one is queued are merged into it). Warnings never change the
 * Kindle's refresh hint (no extra wake-ups, battery first).
 */
@ApplicationScoped
public class WarningsScheduler {

    /** Prefix of the status page ids: {@code weather.warnings.<lat>_<lon>}. */
    public static final String SOURCE_PREFIX = "weather.warnings.";

    private static final System.Logger LOG = System.getLogger(WarningsScheduler.class.getName());

    @Resource
    private ManagedScheduledExecutorService executor;

    @Inject
    private WeatherConfig config;

    @Inject
    private WarningsService warnings;

    @Inject
    private WarningsSettings settings;

    @Inject
    private TargetDirectory targets;

    @Inject
    private TargetLayouts layouts;

    @Inject
    private DataSourceStatus status;

    private final Object lifecycle = new Object();
    private final ReentrantLock tickLock = new ReentrantLock();
    private final AtomicBoolean forcePending = new AtomicBoolean();
    private final AtomicLong ticks = new AtomicLong();
    /**
     * Location id to what was last reported to the status page: the state object (every fetch makes a new one, so
     * two attempts at the same instant are still two reports) and the label (a new target at the same place renames
     * the entry without waiting for the next fetch).
     */
    private final Map<String, Reported> reported = new ConcurrentHashMap<>();

    private record Reported(WarningsState state, LocalizedText label) {
    }
    /** The locations of the last completed check, {@code null} before the first one (read by the render path). */
    private volatile Set<LocationKey> covered;
    private volatile boolean stopped;
    private ScheduledFuture<?> ticking;
    private volatile Future<?> forced;

    /** Starts after the core migrated the database (like the forecast scheduler). */
    void onStart(@Observes InkboardStarted event) {
        start();
    }

    public void start() {
        synchronized (lifecycle) {
            if (ticking != null || stopped) {
                return;
            }
            ticking = executor.scheduleWithFixedDelay(this::tickSafely, config.initialDelay().toMillis(),
                    config.tick().toMillis(), TimeUnit.MILLISECONDS);
            LOG.log(System.Logger.Level.INFO, "Weather warnings check scheduled every " + config.tick().toSeconds()
                    + " s");
        }
    }

    @PreDestroy
    void stop() {
        stopped = true;
        synchronized (lifecycle) {
            if (ticking != null) {
                ticking.cancel(true);
                ticking = null;
            }
        }
        Future<?> pending = forced;
        if (pending != null) {
            pending.cancel(true);
        }
    }

    /** Admin "refresh now": fetches all locations in use in the background. */
    public void requestRefresh() {
        if (stopped || !forcePending.compareAndSet(false, true)) {
            return;
        }
        try {
            forced = executor.submit(() -> {
                tickLock.lock();
                try {
                    forcePending.set(false);
                    if (!stopped) {
                        tickLocked(true);
                    }
                } catch (RuntimeException | LinkageError e) {
                    LOG.log(System.Logger.Level.WARNING, "Weather warnings refresh failed", e);
                } finally {
                    tickLock.unlock();
                }
            });
        } catch (RuntimeException e) {
            forcePending.set(false);
            throw e;
        }
    }

    /**
     * Whether the background fetch covers {@code location}: it was in use at the last check, or there was no check
     * yet. Memory only, for the render path (a preview of the widget on a disabled or unsaved page gets
     * {@code false} and says so instead of "being fetched").
     */
    public boolean covers(LocationKey location) {
        Set<LocationKey> last = covered;
        return last == null || last.contains(location);
    }

    /** Completed ticks (tests). */
    public long ticks() {
        return ticks.get();
    }

    private void tickSafely() {
        try {
            tick(false);
        } catch (VirtualMachineError e) {
            // OutOfMemoryError and the like: log, but do not let the periodic task die (that cancels all later
            // ticks); a StackOverflowError has unwound by now and the next tick runs normally
            LOG.log(System.Logger.Level.ERROR, "Weather warnings tick failed", e);
        } catch (Exception | LinkageError | AssertionError e) {
            LOG.log(System.Logger.Level.WARNING, "Weather warnings tick failed", e);
        }
    }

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
        Map<LocationKey, List<TargetInfo>> used = locations();
        Duration interval = settings.interval();
        for (Map.Entry<LocationKey, List<TargetInfo>> entry : used.entrySet()) {
            if (stopped) {
                return;
            }
            LocationKey location = entry.getKey();
            WarningsState state = force || warnings.isDue(location, interval, warnings.now())
                    ? warnings.refresh(location) : warnings.state(location);
            report(location, entry.getValue(), state);
            // after the outcome: the registry only updates entries that exist
            status.recordNextAttempt(SOURCE_PREFIX + location.id(),
                    warnings.nextAttempt(location, interval, warnings.now()));
        }
        covered = Set.copyOf(used.keySet());
        Set<String> ids = new HashSet<>();
        used.keySet().forEach(location -> ids.add(location.id()));
        for (String id : Set.copyOf(reported.keySet())) {
            if (!ids.contains(id)) {
                reported.remove(id);
                status.remove(SOURCE_PREFIX + id);
            }
        }
        ticks.incrementAndGet();
    }

    /**
     * The targets that show warnings: those with a {@code weather.warnings} widget on an enabled page, grouped by
     * rounded location (ordered by target name), plus those without a location. Reads the database.
     *
     * @param located          location to its targets
     * @param withoutLocation  targets with the widget but no location (they render a notice)
     */
    public record Usage(Map<LocationKey, List<TargetInfo>> located, List<TargetInfo> withoutLocation) {
    }

    public Usage usage() {
        Set<String> withWidget = new HashSet<>();
        for (TargetLayouts.TargetWidgets target : layouts.targets()) {
            for (PlacedWidget widget : target.widgets()) {
                if (WeatherWarningsWidget.ID.equals(widget.typeId())) {
                    withWidget.add(target.targetId());
                }
            }
        }
        Map<LocationKey, List<TargetInfo>> used = new LinkedHashMap<>();
        List<TargetInfo> without = new ArrayList<>();
        for (TargetInfo target : targets.targets()) {
            if (withWidget.contains(target.id())) {
                LocationKey.of(target.latitude(), target.longitude()).ifPresentOrElse(location ->
                        used.computeIfAbsent(location, key -> new ArrayList<>()).add(target), () -> without.add(target));
            }
        }
        return new Usage(used, without);
    }

    /** {@link Usage#located()} of {@link #usage()}. */
    public Map<LocationKey, List<TargetInfo>> locations() {
        return usage().located();
    }

    /** Status page label: "Wetterwarnungen Flur, Küche". */
    public static LocalizedText label(List<TargetInfo> targets) {
        String names = String.join(", ", targets.stream().map(TargetInfo::name).toList());
        return LocalizedText.of(WarningsMessages.get(Locale.GERMAN, "status.label", names),
                WarningsMessages.get(Locale.ENGLISH, "status.label", names));
    }

    private void report(LocationKey location, List<TargetInfo> users, WarningsState state) {
        String id = SOURCE_PREFIX + location.id();
        LocalizedText label = label(users);
        Reported last = reported.get(location.id());
        if (last != null && last.state() == state && last.label().equals(label)) {
            return;
        }
        if (state.lastAttempt() == null) {
            // nothing fetched since the start: the cache file's data counts as the last success
            if (state.data().isPresent()) {
                status.recordSuccess(id, label, state.fetchedAt());
                reported.put(location.id(), new Reported(state, label));
            }
            return;
        }
        if (state.lastError() == null) {
            status.recordSuccess(id, label, state.fetchedAt());
        } else {
            // a new entry starts with the kept data as its last success, so a failure does not read "never fetched"
            if (last == null && state.data().isPresent()) {
                status.recordSuccess(id, label, state.fetchedAt());
            }
            WeatherFailure failure = state.failure() == null ? WeatherFailure.INTERNAL : state.failure();
            status.recordFailure(id, label, state.lastAttempt(), failure.text(), state.lastError());
        }
        reported.put(location.id(), new Reported(state, label));
    }
}
