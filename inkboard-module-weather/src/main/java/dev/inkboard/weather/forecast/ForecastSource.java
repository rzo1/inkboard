package dev.inkboard.weather.forecast;

import dev.inkboard.weather.station.Station;
import java.io.IOException;

/** Something that delivers the current forecast for a station ({@link MosmixForecastSource}, test fakes). */
@FunctionalInterface
public interface ForecastSource {

    /**
     * Fetches the forecast.
     *
     * @param station  the station
     * @param previous the cached forecast of this station, or {@code null}; used for conditional requests
     * @return a new forecast, or {@code previous} with a new {@code fetchedAt} if it is still current
     * @throws IOException on any failure; the caller keeps its old data
     */
    CachedForecast fetch(Station station, CachedForecast previous) throws IOException;
}
