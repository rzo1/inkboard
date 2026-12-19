package dev.inkboard.weather.icon;

import java.util.Objects;

/** The weather icon set: one icon per condition, with day and night variants where sun or moon is shown. */
public enum WeatherIcon {
    CLEAR_DAY(WeatherCondition.CLEAR, false),
    CLEAR_NIGHT(WeatherCondition.CLEAR, true),
    MOSTLY_CLEAR_DAY(WeatherCondition.MOSTLY_CLEAR, false),
    MOSTLY_CLEAR_NIGHT(WeatherCondition.MOSTLY_CLEAR, true),
    PARTLY_CLOUDY_DAY(WeatherCondition.PARTLY_CLOUDY, false),
    PARTLY_CLOUDY_NIGHT(WeatherCondition.PARTLY_CLOUDY, true),
    CLOUDY(WeatherCondition.CLOUDY, false),
    OVERCAST(WeatherCondition.OVERCAST, false),
    FOG(WeatherCondition.FOG, false),
    DRIZZLE(WeatherCondition.DRIZZLE, false),
    RAIN_LIGHT(WeatherCondition.RAIN_LIGHT, false),
    RAIN_HEAVY(WeatherCondition.RAIN_HEAVY, false),
    SHOWERS_DAY(WeatherCondition.SHOWERS, false),
    SHOWERS_NIGHT(WeatherCondition.SHOWERS, true),
    SLEET(WeatherCondition.SLEET, false),
    SNOW(WeatherCondition.SNOW, false),
    SNOW_SHOWERS_DAY(WeatherCondition.SNOW_SHOWERS, false),
    SNOW_SHOWERS_NIGHT(WeatherCondition.SNOW_SHOWERS, true),
    THUNDERSTORM(WeatherCondition.THUNDERSTORM, false),
    HAIL(WeatherCondition.HAIL, false);

    private final WeatherCondition condition;
    private final boolean night;

    WeatherIcon(WeatherCondition condition, boolean night) {
        this.condition = condition;
        this.night = night;
    }

    public WeatherCondition condition() {
        return condition;
    }

    /** {@code true} for the night variants (moon instead of sun). */
    public boolean isNight() {
        return night;
    }

    /** The icon for a condition; {@code night} is ignored for conditions without a night variant. */
    public static WeatherIcon of(WeatherCondition condition, boolean night) {
        Objects.requireNonNull(condition, "condition");
        boolean wantNight = night && condition.hasNightVariant();
        for (WeatherIcon icon : values()) {
            if (icon.condition == condition && icon.night == wantNight) {
                return icon;
            }
        }
        throw new IllegalStateException("no icon for " + condition);
    }
}
