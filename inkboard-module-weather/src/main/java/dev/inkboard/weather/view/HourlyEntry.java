package dev.inkboard.weather.view;

import dev.inkboard.weather.forecast.ForecastStep;
import dev.inkboard.weather.icon.WeatherIcon;
import java.time.ZonedDateTime;
import java.util.Objects;

/**
 * One entry of the hourly strip.
 *
 * @param localTime step time in the display zone
 * @param step      the forecast values
 * @param icon      icon with day/night from the sun position at the station
 */
public record HourlyEntry(ZonedDateTime localTime, ForecastStep step, WeatherIcon icon) {
    public HourlyEntry {
        Objects.requireNonNull(localTime, "localTime");
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(icon, "icon");
    }
}
