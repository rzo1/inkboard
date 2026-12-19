package dev.inkboard.weather.forecast;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * What a widget gets: the best available forecast and how trustworthy it is.
 *
 * @param forecast    the newest forecast we have, empty if there never was a successful fetch
 * @param status      {@link Status#FRESH}, {@link Status#STALE} (show a marker) or {@link Status#MISSING}
 *                    (show an error box)
 * @param age         time since {@link Forecast#fetchedAt()}, {@code null} if there is no forecast
 * @param lastAttempt time of the last fetch attempt, {@code null} if none yet
 * @param lastError   message of the last failed attempt, {@code null} if the last attempt succeeded
 * @param refreshing  a refresh of this station was running when the snapshot was taken
 * @param lastFailure category of {@code lastError} (status page text), {@code null} if there is none
 */
public record ForecastSnapshot(Optional<Forecast> forecast, Status status, Duration age, Instant lastAttempt,
        String lastError, boolean refreshing, WeatherFailure lastFailure) {

    /** Without a failure category: {@link WeatherFailure#INTERNAL} if there is an error. */
    public ForecastSnapshot(Optional<Forecast> forecast, Status status, Duration age, Instant lastAttempt,
            String lastError, boolean refreshing) {
        this(forecast, status, age, lastAttempt, lastError, refreshing,
                lastError == null ? null : WeatherFailure.INTERNAL);
    }

    public enum Status {
        FRESH, STALE, MISSING
    }

    public ForecastSnapshot {
        Objects.requireNonNull(forecast, "forecast");
        Objects.requireNonNull(status, "status");
        if (forecast.isEmpty() != (status == Status.MISSING)) {
            throw new IllegalArgumentException("status MISSING if and only if there is no forecast");
        }
    }

    public boolean isStale() {
        return status == Status.STALE;
    }

    public boolean hasData() {
        return forecast.isPresent();
    }
}
