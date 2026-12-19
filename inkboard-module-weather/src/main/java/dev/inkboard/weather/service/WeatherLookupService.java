package dev.inkboard.weather.service;

import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.weather.widget.WeatherData;
import dev.inkboard.weather.widget.WeatherLookup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * The render path's view of the weather data: station from {@link StationAssignments} (memory), forecast from
 * {@link ForecastService#snapshot} (memory, or the cache file on the very first use of a station). Never
 * fetches and never waits for a running refresh.
 */
@ApplicationScoped
public class WeatherLookupService implements WeatherLookup {

    @Inject
    private StationAssignments assignments;

    @Inject
    private ForecastService forecasts;

    @Override
    public WeatherData lookup(RenderContext ctx) {
        RenderTarget target = ctx.target();
        StationAssignments.Assignment assignment = assignments.resolve(ctx.targetId().orElse(null),
                target.latitude(), target.longitude());
        if (assignment.station() == null) {
            WeatherData.Problem problem = assignment.problem() == StationAssignments.Problem.CATALOG_MISSING
                    ? WeatherData.Problem.CATALOG_MISSING : WeatherData.Problem.NO_LOCATION;
            return WeatherData.problem(problem, forecasts.policy());
        }
        return WeatherData.of(assignment.station(), forecasts.snapshot(assignment.station()), forecasts.policy());
    }
}
