package dev.inkboard.transit.runtime;

import dev.inkboard.spi.InkboardStarted;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.schedule.PlacedWidget;
import dev.inkboard.spi.schedule.TargetLayouts;
import dev.inkboard.spi.status.DataSourceStatus;
import dev.inkboard.transit.cache.DepartureCache;
import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.cache.RateLimiters;
import dev.inkboard.transit.cache.StopSearchCache;
import dev.inkboard.transit.commute.Commute;
import dev.inkboard.transit.commute.CommuteDepartureService;
import dev.inkboard.transit.commute.CommuteView;
import dev.inkboard.transit.config.CommuteRecord;
import dev.inkboard.transit.config.CommuteService;
import dev.inkboard.transit.config.ProviderConfig;
import dev.inkboard.transit.config.ProviderService;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.widget.DeparturesWidget;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import jakarta.enterprise.concurrent.ManagedExecutorService;
import jakarta.enterprise.concurrent.ManagedScheduledExecutorService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The live part of the module: the configured providers (wrapped for the status page), the departure cache, the
 * stop search cache and the background prefetch.
 *
 * <ul>
 *   <li><b>Rendering never waits for the network.</b> {@link #view} only reads the cache
 *       ({@link DepartureCache#snapshot}); a fetch runs on the container's {@code ManagedExecutorService}.</li>
 *   <li><b>Prefetch:</b> every {@link PrefetchLoop#PERIOD} (30 s) the loop looks at the commutes that a
 *       {@code transit.departures} widget on an enabled page of some target shows ({@link TargetLayouts}, cached
 *       {@link #LAYOUT_TTL}); the distinct stops of those inside a window or its lead time (each commute in the
 *       zones of the targets that show it) are refreshed in the background about once per TTL (60 s), oldest data first, so a render finds
 *       data at most about one TTL old. Outside windows and lead times nothing is fetched.</li>
 *   <li>Cache: 60 s TTL, single flight per (provider, stop), stale data for up to 2 h after failures; the prefetch
 *       has its own budget (12 stops per provider and minute), renders and previews share a token bucket per
 *       provider (burst 6, 6/min); a failing provider backs off exponentially (1, 2, 4, 5 min, reset on success);
 *       stop search: own bucket (burst 10, 20/min), 10 min cache.</li>
 *   <li>Shutdown: the tick is cancelled and the HTTP client aborts running exchanges; nothing waits on a lock
 *       (Docker gives 10 s).</li>
 * </ul>
 */
@ApplicationScoped
public class TransitRuntime implements TransitSource {

    private static final Logger LOG = LogManager.getLogger(TransitRuntime.class);
    /** How long the prefetch reuses the targets' layouts (one database read) before reading them again. */
    public static final Duration LAYOUT_TTL = Duration.ofSeconds(60);

    @Inject
    private ProviderService providerService;

    @Inject
    private CommuteService commuteService;

    @Inject
    private TransitHttp http;

    @Inject
    private DataSourceStatus status;

    @Inject
    private Clock clock;

    @Inject
    private Instance<TargetLayouts> layouts;

    @Resource
    private ManagedExecutorService executor;

    @Resource
    private ManagedScheduledExecutorService scheduler;

    private final Map<String, ObservedProvider> providers = new ConcurrentHashMap<>();
    private final Map<String, String> providerNames = new ConcurrentHashMap<>();
    private volatile boolean providersLoaded;
    private volatile boolean stopped;
    private DepartureCache cache;
    private StopSearchCache stopSearch;
    private CommuteDepartureService departures;
    private volatile ScheduledFuture<?> tick;
    /** Set by the first {@link #start}; a repeated {@link InkboardStarted} event schedules nothing. */
    private final AtomicBoolean started = new AtomicBoolean();
    /** The targets' layouts and when they were read ({@link System#nanoTime}); null until first needed. */
    private volatile CachedLayouts cachedLayouts;
    private volatile boolean layoutsMissingLogged;

    private record CachedLayouts(List<TargetLayouts.TargetWidgets> targets, long readAt) {
    }

    /**
     * What the prefetch keeps fresh: each commute some widget shows, paired with the zones of the targets showing
     * it (a commute is fetched only inside its windows plus lead time in one of those zones).
     */
    public record Shown(Map<Commute, Set<ZoneId>> zonesByCommute) {

        public List<Commute> commutes() {
            return List.copyOf(zonesByCommute.keySet());
        }

        /** All zones of targets showing departures (status page). */
        public List<ZoneId> zones() {
            Set<ZoneId> all = new LinkedHashSet<>();
            zonesByCommute.values().forEach(all::addAll);
            return List.copyOf(all);
        }
    }

    @PostConstruct
    void init() {
        Executor refreshes = task -> {
            if (stopped) {
                throw new IllegalStateException("transit runtime stopped");
            }
            executor.execute(task);
        };
        cache = new DepartureCache(clock, DepartureCache.DEFAULT_TTL, DepartureCache.DEFAULT_MAX_STALE_AGE,
                RateLimiters.withDefaults(clock), DepartureCache.DEFAULT_FETCH_LIMIT, refreshes,
                DepartureCache.DEFAULT_REFRESH_GRACE, DepartureCache.DEFAULT_WAIT_TIMEOUT,
                DepartureCache.DEFAULT_MAX_ENTRIES);
        stopSearch = StopSearchCache.withDefaults(clock);
        departures = new CommuteDepartureService(id -> provider(id).map(p -> (DepartureProvider) p), cache, clock);
    }

    /**
     * Starts the prefetch once the migrations have run. Idempotent (contract of {@link InkboardStarted}): the core
     * fires the event again when a transient database failure made an observer fail, and a second event must not
     * schedule a second prefetch tick. Touches no database itself.
     */
    void start(@Observes InkboardStarted event) {
        if (stopped || !started.compareAndSet(false, true)) {
            LOG.debug("Transit prefetch already scheduled (or stopped)");
            return;
        }
        try {
            tick = scheduler.scheduleWithFixedDelay(this::tick, 5, PrefetchLoop.PERIOD.toSeconds(), TimeUnit.SECONDS);
        } catch (RuntimeException e) {
            started.set(false);
            throw e;
        }
        LOG.info("Transit prefetch scheduled every {} s (only commutes inside a window or its lead time)",
                PrefetchLoop.PERIOD.toSeconds());
    }

    /** The scheduled prefetch tick, null before {@link #start} (tests: a repeated start keeps the same one). */
    public ScheduledFuture<?> scheduledTick() {
        return tick;
    }

    /** Never waits: cancels the tick and aborts running HTTP exchanges. */
    @PreDestroy
    void stop() {
        stopped = true;
        ScheduledFuture<?> running = tick;
        if (running != null) {
            running.cancel(true);
        }
        http.abort();
    }

    /** One prefetch pass. Never throws (a failing tick would end the schedule). */
    void tick() {
        try {
            if (!stopped) {
                prefetchNow();
                cache.prune(Duration.ofHours(3));
            }
        } catch (RuntimeException | Error e) {
            if (e instanceof VirtualMachineError) {
                throw e;
            }
            LOG.error("Transit prefetch failed", e);
        }
    }

    /** For tests: one prefetch pass now, on the calling thread (the fetches still run on the executor). */
    public int prefetchNow() {
        Shown shown = shown();
        return new PrefetchLoop(shown::zonesByCommute, departures).tick();
    }

    @Override
    public List<CommuteRecord> commutes() {
        return commuteService.commutes();
    }

    /**
     * The enabled commutes that a {@code transit.departures} widget on an enabled page of some target shows, and the
     * zones of those targets. Nothing is shown (no target, no such widget, or no core layouts available): nothing
     * is prefetched.
     */
    public Shown shown() {
        List<TargetLayouts.TargetWidgets> targets = layouts();
        Map<Long, Commute> commutes = new LinkedHashMap<>();
        Map<Long, Set<ZoneId>> zones = new LinkedHashMap<>();
        List<CommuteRecord> all = null;
        for (TargetLayouts.TargetWidgets target : targets) {
            for (PlacedWidget widget : target.widgets()) {
                if (!DeparturesWidget.ID.equals(widget.typeId())) {
                    continue;
                }
                if (all == null) {
                    all = commuteService.commutes();
                }
                for (CommuteRecord commute : DeparturesWidget.select(all, widget.config())) {
                    commutes.computeIfAbsent(commute.id(), id -> commute.toCommute());
                    zones.computeIfAbsent(commute.id(), id -> new LinkedHashSet<>()).add(target.zone());
                }
            }
        }
        Map<Commute, Set<ZoneId>> paired = new LinkedHashMap<>();
        commutes.forEach((id, commute) -> paired.put(commute, Set.copyOf(zones.get(id))));
        return new Shown(java.util.Collections.unmodifiableMap(paired));
    }

    private List<TargetLayouts.TargetWidgets> layouts() {
        CachedLayouts cached = cachedLayouts;
        long now = System.nanoTime();
        if (cached != null && now - cached.readAt() < LAYOUT_TTL.toNanos()) {
            return cached.targets();
        }
        if (layouts == null || layouts.isUnsatisfied()) {
            if (!layoutsMissingLogged) {
                layoutsMissingLogged = true;
                LOG.warn("No target layouts available: the transit prefetch is idle (renders still fetch)");
            }
            return List.of();
        }
        List<TargetLayouts.TargetWidgets> targets = List.copyOf(layouts.get().targets());
        cachedLayouts = new CachedLayouts(targets, now);
        return targets;
    }

    /** A widget layout changed somewhere: the next prefetch reads the layouts again (tests, admin actions). */
    public void layoutsChanged() {
        cachedLayouts = null;
    }

    /** Waits (bounded) until no departure refresh is running ({@link DepartureCache#awaitIdle}; tests). */
    public boolean awaitIdle(java.time.Duration timeout) throws InterruptedException {
        return cache.awaitIdle(timeout);
    }

    @Override
    public CommuteView view(CommuteRecord commute, ZoneId zone, Instant now) {
        return departures.view(commute.toCommute(), zone, false, now);
    }

    // ---- providers ------------------------------------------------------------------------

    /** The enabled provider with this id, wrapped for the status page. */
    public Optional<ObservedProvider> provider(String id) {
        loadProviders();
        return Optional.ofNullable(providers.get(id));
    }

    /** Status of a provider's departure requests (empty if never used since the start). */
    public ObservedProvider.Status providerStatus(String id) {
        return provider(id).map(ObservedProvider::status).orElse(ObservedProvider.Status.NONE);
    }

    /** The configuration of a provider changed or it was deleted: rebuild it and drop its cached data. */
    public synchronized void providerChanged(String id) {
        providers.remove(id);
        cache.invalidate(id);
        stopSearch.invalidate(id);
        providersLoaded = false;
        if (providerService.find(id).isEmpty()) {
            status.remove(sourceId(id));
            providerNames.remove(id);
        }
    }

    private void loadProviders() {
        if (providersLoaded) {
            return;
        }
        synchronized (this) {
            if (providersLoaded) {
                return;
            }
            for (ProviderConfig config : providerService.providers()) {
                providerNames.put(config.id(), config.name());
                if (!config.enabled()) {
                    providers.remove(config.id());
                    continue;
                }
                providers.computeIfAbsent(config.id(), id -> {
                    try {
                        return new ObservedProvider(config.create(http), clock, listener);
                    } catch (RuntimeException e) {
                        LOG.warn("Transit provider {} cannot be used: {}", id, e.getMessage());
                        return null;
                    }
                });
            }
            providersLoaded = true;
        }
    }

    private final ObservedProvider.Listener listener = new ObservedProvider.Listener() {
        @Override
        public void success(String providerId, Instant at) {
            status.recordSuccess(sourceId(providerId), label(providerId), at);
        }

        @Override
        public void failure(String providerId, Instant at, String message) {
            status.recordFailure(sourceId(providerId), label(providerId), at, message);
        }
    };

    private LocalizedText label(String providerId) {
        String name = providerNames.getOrDefault(providerId, providerId);
        return LocalizedText.of("Abfahrten: " + name, "Departures: " + name);
    }

    public static String sourceId(String providerId) {
        return "transit.provider-" + providerId;
    }

    // ---- explicit admin actions (may wait, bounded) -------------------------------------------

    /**
     * Stop search through the provider (rate limited, cached 10 min).
     *
     * @throws TransitProviderException {@code NOT_CONFIGURED} for an unknown or disabled provider
     */
    public List<Stop> searchStops(String providerId, String query) {
        ObservedProvider provider = provider(providerId).orElseThrow(() -> new TransitProviderException(
                TransitProviderException.Kind.NOT_CONFIGURED, "provider is not configured or disabled"));
        return stopSearch.search(provider, query);
    }

    /** Fetches now (ignores the TTL, still rate limited), waits at most 15 s. For "test" and live preview. */
    public DepartureSnapshot fetchNow(String providerId, String stopId) {
        Optional<ObservedProvider> provider = provider(providerId);
        if (provider.isEmpty()) {
            return DepartureSnapshot.error(new TransitProviderException(TransitProviderException.Kind.NOT_CONFIGURED,
                    "provider is not configured or disabled"));
        }
        return cache.fetchNowBlocking(provider.get(), stopId);
    }

    /** Last known state of a stop without any fetch (status page). */
    public boolean refreshing(String providerId, String stopId) {
        return cache.isRefreshing(providerId, stopId);
    }

    /** Provider id -> name of all configured providers (status page). */
    public Map<String, String> providerNames() {
        loadProviders();
        return new LinkedHashMap<>(providerNames);
    }

    /** For the status endpoint: zones the prefetch checks (those of the targets showing departures). */
    public List<ZoneId> zones() {
        return new ArrayList<>(shown().zones());
    }

    /** For the status endpoint: the provider's backoff after failed requests, empty while it works. */
    public Optional<DepartureCache.Backoff> backoff(String providerId) {
        return cache.backoff(providerId)
                .filter(b -> b.until().isAfter(clock.instant()));
    }
}
