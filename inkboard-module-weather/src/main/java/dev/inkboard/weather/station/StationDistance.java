package dev.inkboard.weather.station;

import java.util.Objects;

/** A station and its distance to a query point. */
public record StationDistance(Station station, double distanceKm) {
    public StationDistance {
        Objects.requireNonNull(station, "station");
    }
}
