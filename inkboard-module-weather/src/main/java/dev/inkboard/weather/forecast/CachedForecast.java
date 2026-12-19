package dev.inkboard.weather.forecast;

import dev.inkboard.weather.http.CacheValidators;
import java.util.Objects;

/** A forecast together with the HTTP validators of the file it came from (for the next conditional GET). */
public record CachedForecast(Forecast forecast, CacheValidators validators) {
    public CachedForecast {
        Objects.requireNonNull(forecast, "forecast");
        validators = validators == null ? CacheValidators.NONE : validators;
    }
}
