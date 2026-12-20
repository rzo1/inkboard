package dev.inkboard.weather.service;

import dev.inkboard.spi.storage.ModuleFiles;
import dev.inkboard.weather.WeatherModule;
import dev.inkboard.weather.warnings.DwdWarningsSource;
import dev.inkboard.weather.warnings.LocationKey;
import dev.inkboard.weather.warnings.WarningsCache;
import dev.inkboard.weather.warnings.WarningsState;
import dev.inkboard.weather.warnings.WarningsStore;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * The warnings cache of the application ({@link WarningsCache} with files in {@code <data dir>/weather/}, fetching
 * through {@link WeatherHttp}, the module's one HTTP client with the public-only SSRF guard).
 *
 * <p>{@link #state} is the only method for the render path (never fetches, never waits); {@link #refresh} and
 * {@link #isDue} are for the background scheduler.
 */
@ApplicationScoped
public class WarningsService {

    @Inject
    private WeatherHttp http;

    @Inject
    private WarningsConfig config;

    @Inject
    private ModuleFiles files;

    @Inject
    private Clock clock;

    private WarningsCache cache;

    @PostConstruct
    void init() {
        cache = new WarningsCache(new DwdWarningsSource(http, config::uri, clock),
                new WarningsStore(files.directory(WeatherModule.ID)), clock);
    }

    public WarningsState state(LocationKey location) {
        return cache.state(location);
    }

    /** When the location is due next (status page "next fetch"). */
    public Instant nextAttempt(LocationKey location, Duration interval, Instant now) {
        return cache.nextAttempt(location, interval, now);
    }

    public boolean isDue(LocationKey location, Duration interval, Instant now) {
        return cache.isDue(location, interval, now);
    }

    public WarningsState refresh(LocationKey location) {
        return cache.refresh(location);
    }

    public Instant now() {
        return clock.instant();
    }
}
