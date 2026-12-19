package dev.inkboard.weather.service;

import dev.inkboard.spi.storage.ModuleFiles;
import dev.inkboard.weather.WeatherModule;
import dev.inkboard.weather.forecast.ForecastCache;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.ForecastStore;
import dev.inkboard.weather.forecast.MosmixForecastSource;
import dev.inkboard.weather.forecast.RefreshPolicy;
import dev.inkboard.weather.station.Station;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Clock;

/**
 * The forecast cache of the application: one {@link ForecastCache} for all stations, backed by files in
 * {@code <data dir>/weather/}, with the default {@link RefreshPolicy} (hourly, cheap thanks to HTTP 304).
 *
 * <p>{@link #snapshot} is the only method for the render path: it never fetches and never waits.
 * {@link #refreshIfDue} and {@link #refresh} fetch on the calling thread and are called by the background
 * scheduler only.
 */
@ApplicationScoped
public class ForecastService {

    @Inject
    private WeatherHttp http;

    @Inject
    private WeatherConfig config;

    @Inject
    private ModuleFiles files;

    @Inject
    private Clock clock;

    private ForecastCache cache;

    @PostConstruct
    void init() {
        MosmixForecastSource source = new MosmixForecastSource(http, config::mosmixUri, clock);
        cache = new ForecastCache(source, new ForecastStore(files.directory(WeatherModule.ID)),
                RefreshPolicy.defaults(), clock);
    }

    public RefreshPolicy policy() {
        return cache.policy();
    }

    /** Render path: the current state of a station, never blocks on the network or a running refresh. */
    public ForecastSnapshot snapshot(Station station) {
        return cache.snapshot(station);
    }

    /** Background scheduler only. */
    /** When the scheduler fetches this station next at the earliest (status page). */
    public java.time.Instant nextRefresh(Station station) {
        return cache.nextRefresh(station);
    }

    public ForecastSnapshot refreshIfDue(Station station) {
        return cache.refreshIfDue(station);
    }

    /** Background only (admin "refresh now" runs on the scheduler's executor). */
    public ForecastSnapshot refresh(Station station) {
        return cache.refresh(station);
    }
}
