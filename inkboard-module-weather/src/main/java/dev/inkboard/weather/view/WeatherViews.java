package dev.inkboard.weather.view;

import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastStep;
import dev.inkboard.weather.icon.WeatherIconMapper;
import dev.inkboard.weather.sun.SolarPosition;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Pure functions that derive what the weather widgets show from a {@link Forecast}. Deterministic for a given
 * forecast, instant and zone.
 *
 * <p><b>Day assignment.</b> MOSMIX values "of the last hour" (precipitation, sunshine, ww, probabilities)
 * describe the hour ending at the step time, so they are assigned to the local day of the hour's midpoint
 * (step time − 30 min): the 00:00 step's rain fell on the previous day. Instantaneous values (temperature,
 * cloud cover) belong to the local day of the step time. Days are grouped by local date in the given zone,
 * so DST change days have 23 or 25 hours.
 */
public final class WeatherViews {

    /** Default display zone. */
    public static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** {@link #current} returns nothing if the nearest step is further away than this (data does not cover now). */
    public static final Duration CURRENT_MAX_DISTANCE = Duration.ofMinutes(90);
    /** Minimum hours a significant ww must occur on a day to dominate it; fog needs {@value #FOG_MIN_HOURS}. */
    public static final int SIGNIFICANT_MIN_HOURS = 2;
    public static final int FOG_MIN_HOURS = 4;

    private static final Duration HALF_HOUR = Duration.ofMinutes(30);

    private WeatherViews() {
    }

    /**
     * Current conditions: the step closest to {@code now} (on a tie the earlier one), or empty if no step is
     * within {@link #CURRENT_MAX_DISTANCE}.
     */
    public static Optional<ForecastStep> current(Forecast forecast, Instant now) {
        Objects.requireNonNull(now, "now");
        ForecastStep best = null;
        long bestDistance = Long.MAX_VALUE;
        for (ForecastStep step : forecast.steps()) {
            long d = Math.abs(Duration.between(now, step.time()).toMillis());
            if (d < bestDistance) {
                best = step;
                bestDistance = d;
            }
        }
        if (best == null || bestDistance > CURRENT_MAX_DISTANCE.toMillis()) {
            return Optional.empty();
        }
        return Optional.of(best);
    }

    /** Hourly strip in {@link #BERLIN}. */
    public static List<HourlyEntry> hourly(Forecast forecast, Instant now, int hours) {
        return hourly(forecast, now, hours, BERLIN);
    }

    /**
     * Hourly strip: the next {@code hours} steps strictly after {@code now}, with local times in {@code zone}
     * and day/night icons for the station's position.
     */
    public static List<HourlyEntry> hourly(Forecast forecast, Instant now, int hours, ZoneId zone) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(zone, "zone");
        if (hours <= 0) {
            return List.of();
        }
        double lat = forecast.station().latitude();
        double lon = forecast.station().longitude();
        List<HourlyEntry> out = new ArrayList<>(hours);
        for (ForecastStep step : forecast.steps()) {
            if (step.time().isAfter(now)) {
                out.add(new HourlyEntry(step.time().atZone(zone), step, WeatherIconMapper.forStep(step, lat, lon)));
                if (out.size() == hours) {
                    break;
                }
            }
        }
        return List.copyOf(out);
    }

    /** Multi-day summary in {@link #BERLIN}. */
    public static List<DaySummary> daily(Forecast forecast, Instant now, int days) {
        return daily(forecast, now, days, BERLIN);
    }

    /**
     * Multi-day summary: up to {@code days} local days starting with today (the local date of {@code now}).
     * Every step of a day is used, also those before {@code now}. Days without any data (beyond the end of
     * the forecast) are omitted; check {@link DaySummary#complete()} for partial days.
     */
    public static List<DaySummary> daily(Forecast forecast, Instant now, int days, ZoneId zone) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(zone, "zone");
        if (days <= 0) {
            return List.of();
        }
        LocalDate today = now.atZone(zone).toLocalDate();
        List<DaySummary> out = new ArrayList<>();
        for (int i = 0; i < days; i++) {
            DaySummary summary = summarize(forecast, today.plusDays(i), zone);
            if (summary.hoursCovered() > 0 || summary.minTemperatureC() != null) {
                out.add(summary);
            }
        }
        return List.copyOf(out);
    }

    /** Summary of one local date (may be empty: {@code hoursCovered == 0} and all values {@code null}). */
    public static DaySummary summarize(Forecast forecast, LocalDate date, ZoneId zone) {
        double lat = forecast.station().latitude();
        double lon = forecast.station().longitude();
        Double min = null;
        Double max = null;
        Double precipitation = null;
        Double probability = null;
        Double sunshineSeconds = null;
        double daylightCloudSum = 0;
        int daylightCloudCount = 0;
        double cloudSum = 0;
        int cloudCount = 0;
        int covered = 0;
        List<Integer> codes = new ArrayList<>();
        for (ForecastStep step : forecast.steps()) {
            if (date.equals(step.time().atZone(zone).toLocalDate())) {
                Double t = step.temperatureC();
                if (t != null) {
                    min = min == null ? t : Math.min(min, t);
                    max = max == null ? t : Math.max(max, t);
                }
                Double cloud = step.iconCloudCoverPct();
                if (cloud != null) {
                    cloudSum += cloud;
                    cloudCount++;
                    if (SolarPosition.isDaylight(lat, lon, step.time())) {
                        daylightCloudSum += cloud;
                        daylightCloudCount++;
                    }
                }
            }
            if (date.equals(step.time().minus(HALF_HOUR).atZone(zone).toLocalDate())) {
                covered++;
                precipitation = add(precipitation, step.precipitationMm());
                sunshineSeconds = add(sunshineSeconds, step.sunshineSeconds());
                Double p = step.displayPrecipitationProbabilityPct();
                if (p != null) {
                    probability = probability == null ? p : Math.max(probability, p);
                }
                if (step.weatherCode() != null) {
                    codes.add(step.weatherCode());
                }
            }
        }
        Double meanCloud = daylightCloudCount > 0 ? Double.valueOf(daylightCloudSum / daylightCloudCount)
                : cloudCount > 0 ? Double.valueOf(cloudSum / cloudCount) : null;
        int hoursInDay = (int) Duration.between(date.atStartOfDay(zone), date.plusDays(1).atStartOfDay(zone)).toHours();
        return new DaySummary(date, min, max,
                precipitation == null ? null : round(precipitation, 1),
                probability == null ? null : (int) Math.round(probability),
                dominantWeatherCode(codes),
                sunshineSeconds == null ? null : round(sunshineSeconds / 3600.0, 1),
                meanCloud,
                covered, hoursInDay);
    }

    /**
     * The weather code that characterizes a day. WMO 4677 orders codes by significance (higher = more
     * significant), so: the highest code that occurs at least {@link #SIGNIFICANT_MIN_HOURS} hours (fog codes:
     * {@link #FOG_MIN_HOURS}); else the highest non-fog code &gt;= 4 that occurs at all; else the most frequent
     * of the dry codes 0-3 (ties: the higher). {@code null} if there are no codes.
     */
    public static Integer dominantWeatherCode(List<Integer> codes) {
        if (codes.isEmpty()) {
            return null;
        }
        Map<Integer, Integer> counts = new HashMap<>();
        codes.forEach(c -> counts.merge(c, 1, Integer::sum));
        Function<Integer, Integer> minHours = c -> isFog(c) ? FOG_MIN_HOURS : SIGNIFICANT_MIN_HOURS;
        Optional<Integer> frequent = counts.entrySet().stream()
                .filter(e -> e.getKey() >= 4 && e.getValue() >= minHours.apply(e.getKey()))
                .map(Map.Entry::getKey)
                .max(Integer::compare);
        if (frequent.isPresent()) {
            return frequent.get();
        }
        Optional<Integer> any = counts.keySet().stream().filter(c -> c >= 4 && !isFog(c)).max(Integer::compare);
        if (any.isPresent()) {
            return any.get();
        }
        return counts.entrySet().stream()
                .filter(e -> e.getKey() < 4)
                .max(Map.Entry.<Integer, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                .map(Map.Entry::getKey)
                .orElse(null);
    }

    private static boolean isFog(int code) {
        return (code >= 40 && code <= 49) || (code >= 30 && code <= 35) || code == 28 || (code >= 4 && code <= 12);
    }

    private static Double add(Double sum, Double value) {
        if (value == null) {
            return sum;
        }
        return sum == null ? value : sum + value;
    }

    private static double round(double value, int decimals) {
        double f = Math.pow(10, decimals);
        return Math.round(value * f) / f;
    }
}
