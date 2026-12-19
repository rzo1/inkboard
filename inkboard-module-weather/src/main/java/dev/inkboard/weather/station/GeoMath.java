package dev.inkboard.weather.station;

/** Great-circle distance on a spherical earth. */
public final class GeoMath {

    /** IUGG mean earth radius in km. */
    public static final double EARTH_RADIUS_KM = 6371.0088;

    private GeoMath() {
    }

    /** Haversine distance in kilometres between two points given in decimal degrees. */
    public static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        double phi1 = Math.toRadians(lat1);
        double phi2 = Math.toRadians(lat2);
        double dPhi = Math.toRadians(lat2 - lat1);
        double dLambda = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dPhi / 2) * Math.sin(dPhi / 2)
                + Math.cos(phi1) * Math.cos(phi2) * Math.sin(dLambda / 2) * Math.sin(dLambda / 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    /** @throws IllegalArgumentException unless latitude is in [-90, 90] and longitude in [-180, 180] */
    public static void checkCoordinates(double latitude, double longitude) {
        if (!(latitude >= -90 && latitude <= 90)) {
            throw new IllegalArgumentException("latitude out of range: " + latitude);
        }
        if (!(longitude >= -180 && longitude <= 180)) {
            throw new IllegalArgumentException("longitude out of range: " + longitude);
        }
    }
}
