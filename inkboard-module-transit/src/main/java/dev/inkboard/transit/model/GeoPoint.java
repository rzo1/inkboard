package dev.inkboard.transit.model;

/** WGS84 coordinate in decimal degrees. */
public record GeoPoint(double latitude, double longitude) {

    public GeoPoint {
        if (!(latitude >= -90 && latitude <= 90) || !(longitude >= -180 && longitude <= 180)) {
            throw new IllegalArgumentException("not a WGS84 coordinate: " + latitude + ", " + longitude);
        }
    }

    /** Returns a point, or {@code null} if the values are not a valid WGS84 coordinate. */
    public static GeoPoint ofNullable(double latitude, double longitude) {
        if (latitude >= -90 && latitude <= 90 && longitude >= -180 && longitude <= 180) {
            return new GeoPoint(latitude, longitude);
        }
        return null;
    }
}
