package dev.inkboard.weather.view;

import dev.inkboard.weather.icon.WeatherIcon;
import dev.inkboard.weather.icon.WeatherIconMapper;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Summary of one local calendar day. Values are {@code null} if no step of the day had them.
 *
 * @param date                           local date
 * @param minTemperatureC                minimum of the hourly temperatures
 * @param maxTemperatureC                maximum of the hourly temperatures
 * @param precipitationMm                sum of the hourly precipitation (RR1c)
 * @param maxPrecipitationProbabilityPct maximum hourly precipitation probability (R101, else wwP)
 * @param dominantWeatherCode            dominant significant weather of the day, see {@link WeatherViews}
 * @param sunshineHours                  sum of the hourly sunshine duration in hours
 * @param meanCloudCoverPct              mean cloud cover (Neff, else N) of the daylight hours, or of all hours
 *                                       if none are daylight
 * @param hoursCovered                   number of forecast hours that fall into the day
 * @param hoursInDay                     length of the day in the zone: 24, or 23/25 on DST change days
 */
public record DaySummary(
        LocalDate date,
        Double minTemperatureC,
        Double maxTemperatureC,
        Double precipitationMm,
        Integer maxPrecipitationProbabilityPct,
        Integer dominantWeatherCode,
        Double sunshineHours,
        Double meanCloudCoverPct,
        int hoursCovered,
        int hoursInDay) {

    public DaySummary {
        Objects.requireNonNull(date, "date");
    }

    /** Whether the forecast covers every hour of the day. */
    public boolean complete() {
        return hoursCovered >= hoursInDay;
    }

    /** Day icon for the dominant weather and the daytime cloud cover (always the day variant). */
    public WeatherIcon icon() {
        return WeatherIconMapper.icon(dominantWeatherCode, meanCloudCoverPct, false);
    }
}
