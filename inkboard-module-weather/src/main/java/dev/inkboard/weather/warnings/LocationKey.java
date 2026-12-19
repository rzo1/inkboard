package dev.inkboard.weather.warnings;

import java.util.Locale;
import java.util.Optional;

/**
 * A target location rounded to 3 decimals (about 100 m): targets in the same place share one fetch, one cache file
 * and one status page entry. The rounded point is also what is sent to DWD.
 *
 * @param latitude  rounded, -90..90
 * @param longitude rounded, -180..180
 */
public record LocationKey(double latitude, double longitude) {

    public LocationKey {
        if (!(latitude >= -90 && latitude <= 90) || !(longitude >= -180 && longitude <= 180)) {
            throw new IllegalArgumentException("coordinates out of range");
        }
        latitude = round(latitude);
        longitude = round(longitude);
    }

    /** The key of a location, empty without one (both coordinates are needed). */
    public static Optional<LocationKey> of(Double latitude, Double longitude) {
        if (latitude == null || longitude == null || latitude.isNaN() || longitude.isNaN()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new LocationKey(latitude, longitude));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Parses {@link #id()}; empty if malformed. */
    public static Optional<LocationKey> parse(String id) {
        if (id == null || !id.matches("-?\\d{1,2}\\.\\d{3}_-?\\d{1,3}\\.\\d{3}")) {
            return Optional.empty();
        }
        String[] parts = id.split("_");
        return of(Double.valueOf(parts[0]), Double.valueOf(parts[1]));
    }

    /** {@code "49.070_9.150"}: part of a file name and a status source id. */
    public String id() {
        return String.format(Locale.ROOT, "%.3f_%.3f", latitude, longitude);
    }

    /** {@code "49.070, 9.150"} for labels. */
    public String display() {
        return String.format(Locale.ROOT, "%.3f, %.3f", latitude, longitude);
    }

    private static double round(double value) {
        double rounded = Math.round(value * 1000.0) / 1000.0;
        return rounded == 0.0 ? 0.0 : rounded; // no -0.0
    }
}
