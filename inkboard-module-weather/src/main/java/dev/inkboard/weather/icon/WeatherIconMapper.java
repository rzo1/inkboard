package dev.inkboard.weather.icon;

import dev.inkboard.weather.forecast.ForecastStep;
import dev.inkboard.weather.sun.SolarPosition;

/**
 * Maps MOSMIX significant weather ({@code ww}, WMO code table 4677), cloud cover and day/night to an icon.
 *
 * <p>Precipitation, fog and thunder codes decide the condition directly (table in {@link #condition}).
 * The cloud codes 0-3 ("change of sky" in WMO, used by MOSMIX for dry weather), the other dry codes and a
 * missing {@code ww} are decided by cloud cover in oktas (okta = round(% * 8 / 100)), following the German
 * terms DWD uses: 0 wolkenlos = clear, 1-3 heiter = mostly clear, 4-6 wolkig = partly cloudy,
 * 7 stark bewölkt = cloudy, 8 bedeckt = overcast. Without cloud cover, ww 0/1/2/3 map to
 * clear/mostly clear/partly cloudy/overcast.
 */
public final class WeatherIconMapper {

    private WeatherIconMapper() {
    }

    /** Icon for a forecast step at a place; day or night from the sun elevation at the step's time. */
    public static WeatherIcon forStep(ForecastStep step, double latitude, double longitude) {
        boolean night = !SolarPosition.isDaylight(latitude, longitude, step.time());
        return icon(step.weatherCode(), step.iconCloudCoverPct(), night);
    }

    /** Icon for a weather code, cloud cover in percent (both may be {@code null}) and day/night. */
    public static WeatherIcon icon(Integer ww, Double cloudCoverPct, boolean night) {
        return WeatherIcon.of(condition(ww, cloudCoverPct), night);
    }

    /**
     * Condition for a WMO 4677 present-weather code:
     * <pre>
     * 95-99, 91-94, 29, 17, 19, 13      thunderstorm
     * 87-90, 27                          hail (incl. snow pellets / small hail showers)
     * 85-86, 26                          snow showers
     * 83-84, 79, 66-69, 56-57, 23-24     sleet (rain and snow, freezing rain/drizzle, ice pellets)
     * 82                                 heavy rain (violent showers)
     * 80-81, 25                          showers
     * 70-78, 36-39, 22                   snow (incl. drifting/blowing snow)
     * 62-65                              heavy rain (moderate and heavy)
     * 58-61, 21                          light rain (incl. drizzle and rain)
     * 50-55, 20                          drizzle
     * 40-49, 30-35, 28, 10-12, 4-9       fog (incl. mist, haze, dust)
     * 0-3, 14-16, 18, other, null        by cloud cover
     * </pre>
     */
    public static WeatherCondition condition(Integer ww, Double cloudCoverPct) {
        if (ww != null) {
            int c = ww;
            if (c >= 91 || c == 29 || c == 17 || c == 19 || c == 13) {
                return c <= 99 ? WeatherCondition.THUNDERSTORM : byCloud(null, cloudCoverPct);
            }
            if ((c >= 87 && c <= 90) || c == 27) {
                return WeatherCondition.HAIL;
            }
            if (c == 85 || c == 86 || c == 26) {
                return WeatherCondition.SNOW_SHOWERS;
            }
            if (c == 83 || c == 84 || c == 79 || (c >= 66 && c <= 69) || c == 56 || c == 57 || c == 23 || c == 24) {
                return WeatherCondition.SLEET;
            }
            if (c == 82) {
                return WeatherCondition.RAIN_HEAVY;
            }
            if (c == 80 || c == 81 || c == 25) {
                return WeatherCondition.SHOWERS;
            }
            if ((c >= 70 && c <= 78) || (c >= 36 && c <= 39) || c == 22) {
                return WeatherCondition.SNOW;
            }
            if (c >= 62 && c <= 65) {
                return WeatherCondition.RAIN_HEAVY;
            }
            if ((c >= 58 && c <= 61) || c == 21) {
                return WeatherCondition.RAIN_LIGHT;
            }
            if ((c >= 50 && c <= 55) || c == 20) {
                return WeatherCondition.DRIZZLE;
            }
            if ((c >= 40 && c <= 49) || (c >= 30 && c <= 35) || c == 28 || (c >= 4 && c <= 12)) {
                return WeatherCondition.FOG;
            }
        }
        return byCloud(ww, cloudCoverPct);
    }

    /** Okta (0-8) from a cloud cover percentage, clamped. */
    public static int okta(double cloudCoverPct) {
        double pct = Math.max(0, Math.min(100, cloudCoverPct));
        return (int) Math.round(pct * 8 / 100);
    }

    private static WeatherCondition byCloud(Integer ww, Double cloudCoverPct) {
        if (cloudCoverPct != null && Double.isFinite(cloudCoverPct)) {
            int okta = okta(cloudCoverPct);
            if (okta == 0) {
                return WeatherCondition.CLEAR;
            }
            if (okta <= 3) {
                return WeatherCondition.MOSTLY_CLEAR;
            }
            if (okta <= 6) {
                return WeatherCondition.PARTLY_CLOUDY;
            }
            return okta == 7 ? WeatherCondition.CLOUDY : WeatherCondition.OVERCAST;
        }
        if (ww != null) {
            switch (ww) {
                case 0 -> {
                    return WeatherCondition.CLEAR;
                }
                case 1 -> {
                    return WeatherCondition.MOSTLY_CLEAR;
                }
                case 2 -> {
                    return WeatherCondition.PARTLY_CLOUDY;
                }
                case 3 -> {
                    return WeatherCondition.OVERCAST;
                }
                default -> {
                    // fall through to the neutral default
                }
            }
        }
        return WeatherCondition.CLOUDY;
    }
}
