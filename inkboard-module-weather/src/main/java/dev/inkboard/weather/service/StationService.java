package dev.inkboard.weather.service;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.status.DataSourceStatus;
import dev.inkboard.spi.storage.ModuleFiles;
import dev.inkboard.weather.WeatherModule;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.station.StationCatalog;
import dev.inkboard.weather.station.StationCatalogLoader;
import dev.inkboard.weather.station.StationDistance;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The MOSMIX station catalog in memory: nearest station and picker search. Reads never touch the network or
 * wait: they see the catalog that was loaded last (or none yet). Loading and refreshing
 * ({@link #refreshIfDue()}, {@link #refresh()}) run on the background scheduler only.
 *
 * <p>The raw file is cached in {@code <data dir>/weather/}; it is refreshed weekly
 * ({@link StationCatalogLoader#REFRESH_INTERVAL}), after a failure again after {@link #RETRY_AFTER_FAILURE}.
 */
@ApplicationScoped
public class StationService {

    /** Id of the station catalog on the status page. */
    public static final String SOURCE_ID = "weather.catalog";
    public static final LocalizedText SOURCE_LABEL = LocalizedText.of("DWD-Stationsliste", "DWD station list");
    /** Retry interval after a failed catalog download. */
    public static final Duration RETRY_AFTER_FAILURE = Duration.ofMinutes(15);

    private static final System.Logger LOG = System.getLogger(StationService.class.getName());

    @Inject
    private WeatherHttp http;

    @Inject
    private WeatherConfig config;

    @Inject
    private ModuleFiles files;

    @Inject
    private DataSourceStatus status;

    @Inject
    private Clock clock;

    private StationCatalogLoader loader;
    private final ReentrantLock refreshLock = new ReentrantLock();

    /** The current catalog with its memo of nearest-station lookups; {@code null} until one is loaded. */
    private volatile Loaded loaded;
    private volatile Instant lastAttempt;
    private volatile String lastError;
    private volatile boolean triedCache;

    private record Point(double latitude, double longitude) {
    }

    private record Loaded(StationCatalog catalog, Instant fetchedAt, ConcurrentMap<Point, Optional<StationDistance>> nearest) {
    }

    /** Catalog state for the UI. */
    public record CatalogState(boolean available, int stations, Instant fetchedAt, Instant lastAttempt,
            String lastError) {
    }

    @PostConstruct
    void init() {
        loader = new StationCatalogLoader(http, config.catalogUri(), files.directory(WeatherModule.ID));
    }

    /** The loaded catalog, if any. Never blocks. */
    public Optional<StationCatalog> catalog() {
        Loaded current = loaded;
        return current == null ? Optional.empty() : Optional.of(current.catalog());
    }

    public CatalogState state() {
        Loaded current = loaded;
        return new CatalogState(current != null, current == null ? 0 : current.catalog().size(),
                current == null ? null : current.fetchedAt(), lastAttempt, lastError);
    }

    /** The station nearest to a point, with its distance; empty if no catalog is loaded yet. Never blocks. */
    public Optional<StationDistance> nearest(double latitude, double longitude) {
        Loaded current = loaded;
        if (current == null) {
            return Optional.empty();
        }
        Point point = new Point(latitude, longitude);
        Optional<StationDistance> hit = current.nearest().get(point);
        if (hit == null) {
            hit = current.catalog().nearest(latitude, longitude, 1).stream().findFirst();
            if (current.nearest().size() < 1000) {
                current.nearest().put(point, hit);
            }
        }
        return hit;
    }

    /** The {@code limit} nearest stations; empty if no catalog is loaded yet. */
    public List<StationDistance> nearest(double latitude, double longitude, int limit) {
        Loaded current = loaded;
        return current == null ? List.of() : current.catalog().nearest(latitude, longitude, limit);
    }

    /** Picker search; empty if no catalog is loaded yet. */
    public List<Station> search(String query, int limit) {
        Loaded current = loaded;
        return current == null ? List.of() : current.catalog().search(query, limit);
    }

    public Optional<Station> byId(String id) {
        Loaded current = loaded;
        return current == null ? Optional.empty() : current.catalog().byId(id);
    }

    /**
     * Background only: loads the cached file on first use, then downloads the catalog if there is none, if it
     * is older than a week, or after a failure once the retry interval has passed. Never throws.
     */
    public void refreshIfDue() {
        if (!refreshLock.tryLock()) {
            return;
        }
        try {
            loadCachedOnce();
            if (due(clock.instant())) {
                download();
            }
            reportNext();
        } finally {
            refreshLock.unlock();
        }
    }

    /**
     * Loads the catalog cached in the data directory, no network (application start, so the first render after a
     * restart already has the stations). Does nothing if it was tried before. Never throws.
     */
    public void loadCached() {
        refreshLock.lock();
        try {
            loadCachedOnce();
        } finally {
            refreshLock.unlock();
        }
    }

    private void loadCachedOnce() {
        if (triedCache) {
            return;
        }
        triedCache = true;
        try {
            loader.loadCached().ifPresent(catalog -> {
                Instant at = loader.cachedAt().orElse(clock.instant());
                publish(catalog, at);
                status.recordSuccess(SOURCE_ID, SOURCE_LABEL, at);
                LOG.log(System.Logger.Level.INFO, "Weather station catalog loaded from the cache: "
                        + catalog.size() + " stations");
            });
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Cannot read the cached weather station catalog: " + e);
        }
    }

    /** Background only: downloads the catalog now (admin "refresh"). Never throws. */
    public void refresh() {
        refreshLock.lock();
        try {
            download();
            reportNext();
        } finally {
            refreshLock.unlock();
        }
    }

    boolean due(Instant now) {
        Instant attempt = lastAttempt;
        if (lastError != null && attempt != null && now.isBefore(attempt.plus(RETRY_AFTER_FAILURE))
                && !now.isBefore(attempt.minus(RETRY_AFTER_FAILURE))) {
            return false;
        }
        Loaded current = loaded;
        if (current == null) {
            return true;
        }
        Duration age = Duration.between(current.fetchedAt(), now);
        return age.isNegative() ? age.abs().compareTo(RETRY_AFTER_FAILURE) > 0
                : age.compareTo(StationCatalogLoader.REFRESH_INTERVAL) >= 0;
    }

    /**
     * When {@link #due} turns true at the earliest (status page "next fetch"): after a failure not before the retry
     * interval, without a catalog at once, else a week after the catalog was fetched.
     */
    Instant nextAttempt(Instant now) {
        Loaded current = loaded;
        Instant next;
        if (current == null) {
            next = now;
        } else {
            Duration age = Duration.between(current.fetchedAt(), now);
            next = age.isNegative() && age.abs().compareTo(RETRY_AFTER_FAILURE) > 0 ? now
                    : current.fetchedAt().plus(StationCatalogLoader.REFRESH_INTERVAL);
        }
        Instant attempt = lastAttempt;
        if (lastError != null && attempt != null && now.isBefore(attempt.plus(RETRY_AFTER_FAILURE))
                && !now.isBefore(attempt.minus(RETRY_AFTER_FAILURE))) {
            Instant retry = attempt.plus(RETRY_AFTER_FAILURE);
            return retry.isAfter(next) ? retry : next;
        }
        return next;
    }

    private void reportNext() {
        status.recordNextAttempt(SOURCE_ID, nextAttempt(clock.instant()));
    }

    private void download() {
        Instant attempt = clock.instant();
        lastAttempt = attempt;
        try {
            StationCatalog catalog = loader.refresh();
            publish(catalog, attempt);
            lastError = null;
            status.recordSuccess(SOURCE_ID, SOURCE_LABEL, attempt);
            LOG.log(System.Logger.Level.INFO, "Weather station catalog downloaded: " + catalog.size() + " stations");
        } catch (IOException | RuntimeException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            lastError = message;
            status.recordFailure(SOURCE_ID, SOURCE_LABEL, attempt,
                    dev.inkboard.weather.forecast.WeatherFailure.of(e).text(), message);
            LOG.log(System.Logger.Level.WARNING, "Weather station catalog download failed"
                    + (loaded == null ? " (no catalog yet)" : ", keeping the cached one") + ": " + message);
        }
    }

    private void publish(StationCatalog catalog, Instant fetchedAt) {
        loaded = new Loaded(catalog, fetchedAt, new ConcurrentHashMap<>());
    }
}
