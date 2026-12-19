package dev.inkboard.spi.render;

import dev.inkboard.spi.LocalizedText;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * What a widget tells the core about the data it has just rendered: where it came from, how old it
 * is and how old it may be. The core shows a stale marker in the footer of the image (for example
 * "Wetter 3 h alt") when {@code dataTime + expectedMaxAge} lies before the render time.
 *
 * @param sourceId       stable id of the data source, {@code "<module id>.<name>"}, for example
 *                       {@code "weather.mosmix"}; several reports of the same source are merged (the
 *                       oldest data wins)
 * @param label          short name shown in the marker, for example "Wetter" / "Weather"
 * @param dataTime       when the rendered data was fetched successfully
 * @param expectedMaxAge how old the data may become before it counts as stale (normally a bit more
 *                       than the refresh interval of the source)
 */
public record DataReport(String sourceId, LocalizedText label, Instant dataTime, Duration expectedMaxAge) {

    public DataReport {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(dataTime, "dataTime");
        Objects.requireNonNull(expectedMaxAge, "expectedMaxAge");
        if (expectedMaxAge.isNegative()) {
            throw new IllegalArgumentException("expectedMaxAge must not be negative");
        }
    }

    /** True if the data is older than allowed at {@code now}. */
    public boolean isStale(Instant now) {
        return dataTime.plus(expectedMaxAge).isBefore(now);
    }

    /** Age of the data at {@code now}; zero for data from the future. */
    public Duration age(Instant now) {
        Duration age = Duration.between(dataTime, now);
        return age.isNegative() ? Duration.ZERO : age;
    }
}
