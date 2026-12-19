package dev.inkboard.weather.icon;

/** Weather condition classes shown as icons. */
public enum WeatherCondition {
    CLEAR(true),
    MOSTLY_CLEAR(true),
    PARTLY_CLOUDY(true),
    CLOUDY(false),
    OVERCAST(false),
    FOG(false),
    DRIZZLE(false),
    RAIN_LIGHT(false),
    RAIN_HEAVY(false),
    SHOWERS(true),
    SLEET(false),
    SNOW(false),
    SNOW_SHOWERS(true),
    THUNDERSTORM(false),
    HAIL(false);

    private final boolean hasNightVariant;

    WeatherCondition(boolean hasNightVariant) {
        this.hasNightVariant = hasNightVariant;
    }

    /** Whether sun or moon is part of the icon (and it therefore has a day and a night variant). */
    public boolean hasNightVariant() {
        return hasNightVariant;
    }
}
