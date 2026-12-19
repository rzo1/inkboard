package dev.inkboard.weather.warnings;

import dev.inkboard.weather.forecast.WeatherFailure;
import java.time.Instant;
import java.util.Optional;

/**
 * What is known about the warnings of one location (immutable; the render path reads it without locks).
 *
 * @param data        the last successful fetch, empty if none yet
 * @param lastAttempt the last fetch attempt since the start, {@code null} if none
 * @param lastError   the error of the last attempt, {@code null} if it succeeded
 * @param failure     the category of {@code lastError}, {@code null} if it succeeded
 */
public record WarningsState(Optional<WarningSet> data, Instant lastAttempt, String lastError, WeatherFailure failure) {

    public static final WarningsState EMPTY = new WarningsState(Optional.empty(), null, null, null);

    public WarningsState {
        data = data == null ? Optional.empty() : data;
    }

    public static WarningsState of(WarningSet set) {
        return new WarningsState(Optional.of(set), null, null, null);
    }

    /** When the last success was, {@code null} if never. */
    public Instant fetchedAt() {
        return data.map(WarningSet::fetchedAt).orElse(null);
    }
}
