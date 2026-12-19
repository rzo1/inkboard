package dev.inkboard.weather.widget;

import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.RefreshPolicy;
import dev.inkboard.weather.station.Station;
import java.util.Objects;

/**
 * What a weather widget gets for one render: the station of the target and the cached forecast state, or the
 * reason why there is no station.
 *
 * @param station  the station, or {@code null} with a {@code problem}
 * @param problem  why there is no station, or {@code null}
 * @param snapshot the cache state of the station, or {@code null} without a station
 * @param policy   refresh/staleness rules of the cache (for the footer's stale marker)
 */
public record WeatherData(Station station, Problem problem, ForecastSnapshot snapshot, RefreshPolicy policy) {

    /** Why there is no station. */
    public enum Problem {
        /** neither a location nor a manually chosen station */
        NO_LOCATION,
        /** the station catalog is not loaded yet */
        CATALOG_MISSING
    }

    public WeatherData {
        Objects.requireNonNull(policy, "policy");
        if ((station == null) == (problem == null)) {
            throw new IllegalArgumentException("either a station or a problem");
        }
        if (station != null) {
            Objects.requireNonNull(snapshot, "snapshot");
        }
    }

    public static WeatherData of(Station station, ForecastSnapshot snapshot, RefreshPolicy policy) {
        return new WeatherData(station, null, snapshot, policy);
    }

    public static WeatherData problem(Problem problem, RefreshPolicy policy) {
        return new WeatherData(null, problem, null, policy);
    }
}
