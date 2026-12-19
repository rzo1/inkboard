package dev.inkboard.weather.forecast;

import dev.inkboard.weather.station.Station;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * An immutable MOSMIX forecast for one station.
 *
 * @param station   the station
 * @param issueTime DWD issue time of the forecast run
 * @param fetchedAt when the data was last confirmed current by DWD (download or HTTP 304)
 * @param steps     hourly steps, sorted by time, unique times
 */
public record Forecast(Station station, Instant issueTime, Instant fetchedAt, List<ForecastStep> steps) {

    public Forecast {
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(issueTime, "issueTime");
        Objects.requireNonNull(fetchedAt, "fetchedAt");
        List<ForecastStep> sorted = new ArrayList<>(Objects.requireNonNull(steps, "steps"));
        sorted.sort(Comparator.comparing(ForecastStep::time));
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i).time().equals(sorted.get(i - 1).time())) {
                throw new IllegalArgumentException("duplicate forecast step " + sorted.get(i).time());
            }
        }
        steps = List.copyOf(sorted);
    }

    public Forecast withFetchedAt(Instant newFetchedAt) {
        return new Forecast(station, issueTime, newFetchedAt, steps);
    }

    /** Time of the last step, or the issue time if there are no steps. */
    public Instant validUntil() {
        return steps.isEmpty() ? issueTime : steps.getLast().time();
    }
}
