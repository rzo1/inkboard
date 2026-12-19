package dev.inkboard.spi.render;

import java.time.ZoneId;
import java.util.Locale;
import java.util.Objects;

/**
 * What a widget needs to know about the device it is drawn for.
 *
 * @param width      width of the page canvas in pixels (the canvas the widgets draw on, i.e. the
 *                   device resolution as the viewer sees it after the configured rotation)
 * @param height     height of the page canvas in pixels
 * @param rotation   clockwise rotation in degrees that the core applies to the finished canvas (0, 90, 180, 270);
 *                   informational, widgets always draw upright
 * @param grayLevels number of gray levels of the display, 2..256
 * @param locale     language and formats of rendered output
 * @param zone       time zone of the device's location
 * @param latitude   location for weather and sun position, or {@code null} if not configured
 * @param longitude  see {@code latitude}
 */
public record RenderTarget(int width, int height, int rotation, int grayLevels, Locale locale, ZoneId zone,
        Double latitude, Double longitude) {

    public RenderTarget {
        if (width < 1 || height < 1) {
            throw new IllegalArgumentException("Invalid canvas size " + width + "x" + height);
        }
        if (rotation != 0 && rotation != 90 && rotation != 180 && rotation != 270) {
            throw new IllegalArgumentException("Invalid rotation " + rotation);
        }
        if (grayLevels < 2 || grayLevels > 256) {
            throw new IllegalArgumentException("Invalid number of gray levels " + grayLevels);
        }
        Objects.requireNonNull(locale, "locale");
        Objects.requireNonNull(zone, "zone");
    }

    /** True if a location is configured. */
    public boolean hasLocation() {
        return latitude != null && longitude != null;
    }
}
