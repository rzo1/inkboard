package dev.inkboard.weather.forecast;

/** Unit conversions from MOSMIX units to the display units (°C, km/h, hPa, mm, hours). */
public final class Units {

    public static final double KELVIN_OFFSET = 273.15;
    public static final double KMH_PER_MS = 3.6;

    private Units() {
    }

    /** Kelvin to degrees Celsius. */
    public static double kelvinToCelsius(double kelvin) {
        return kelvin - KELVIN_OFFSET;
    }

    /** Metres per second to kilometres per hour. */
    public static double msToKmh(double metresPerSecond) {
        return metresPerSecond * KMH_PER_MS;
    }

    /** Pascal to hectopascal. */
    public static double paToHpa(double pascal) {
        return pascal / 100.0;
    }

    /** kg/m² of water equals mm of precipitation; kept as a named conversion for clarity. */
    public static double kgPerSquareMetreToMm(double kgPerSquareMetre) {
        return kgPerSquareMetre;
    }

    /** Seconds to hours. */
    public static double secondsToHours(double seconds) {
        return seconds / 3600.0;
    }

    /**
     * Rounds to 2 decimals, removing the binary noise of the conversions (271.35 K is -1.8 °C, not
     * -1.8000000000000114). MOSMIX values have at most 2 decimals, so nothing meaningful is lost.
     */
    public static double round2(double value) {
        // above 1e15 a double has no fractional digits left (and value * 100 would saturate Math.round's long)
        if (!Double.isFinite(value) || Math.abs(value) >= 1e15) {
            return value;
        }
        return Math.round(value * 100.0) / 100.0;
    }
}
