package dev.inkboard.spi.target;

import java.time.ZoneId;
import java.util.Locale;
import java.util.Objects;

/**
 * What a module may know about a configured target (device) outside of rendering, for example to
 * prefetch data for its location in the background.
 *
 * @param id        stable id of the target
 * @param name      display name
 * @param latitude  location, or {@code null} if not configured (latitude and longitude only together)
 * @param longitude see {@code latitude}
 * @param zone      time zone of the device's location
 * @param locale    language and formats of the device's images
 */
public record TargetInfo(String id, String name, Double latitude, Double longitude, ZoneId zone, Locale locale) {

    public TargetInfo {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(zone, "zone");
        Objects.requireNonNull(locale, "locale");
        if ((latitude == null) != (longitude == null)) {
            throw new IllegalArgumentException("latitude and longitude only together");
        }
    }

    /** True if a location is configured. */
    public boolean hasLocation() {
        return latitude != null && longitude != null;
    }
}
