package dev.inkboard.weather.widget;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/** Time, duration and date texts of the {@code weather.sunmoon} widget, German or English. */
public final class SunMoonFormat {

    private SunMoonFormat() {
    }

    /** {@code "08:15"}, rounded to the nearest minute (as almanacs print rise and set). */
    public static String time(ZonedDateTime time) {
        return WeatherFormat.time(time.plusSeconds(30).truncatedTo(ChronoUnit.MINUTES));
    }

    /** {@code "8 h 13 min"}, {@code "24 h"}, {@code "45 min"}, {@code "0 min"}; rounded to the minute. */
    public static String duration(Duration duration) {
        long minutes = Math.round(duration.toSeconds() / 60.0);
        long hours = minutes / 60;
        long rest = minutes % 60;
        if (hours == 0) {
            return rest + " min";
        }
        return rest == 0 ? hours + " h" : hours + " h " + rest + " min";
    }

    /**
     * Signed change of the day length: whole minutes from one minute on ({@code "+1 min"}, {@code "-3 min"}),
     * seconds below ({@code "+12 s"}, {@code "-5 s"}), {@code "±0 min"} without change.
     */
    public static String change(Duration change) {
        long seconds = change.toSeconds();
        if (seconds == 0) {
            return "±0 min";
        }
        String sign = seconds > 0 ? "+" : "-";
        long abs = Math.abs(seconds);
        if (abs < 60) {
            return sign + abs + " s";
        }
        return sign + Math.round(abs / 60.0) + " min";
    }

    /** Illuminated fraction as whole percent ({@code "73"}). */
    public static String percent(double fraction) {
        return Long.toString(Math.round(Math.max(0, Math.min(1, fraction)) * 100));
    }

    /** {@code "Do 24.12."} / {@code "Thu 24 Dec"}; with {@code withTime} also {@code " 02:28"}. */
    public static String date(Instant instant, ZoneId zone, Locale locale, boolean withTime) {
        ZonedDateTime local = instant.atZone(zone);
        String text = WeatherFormat.weekday(local.getDayOfWeek(), locale) + " "
                + WeatherFormat.date(local.toLocalDate(), locale);
        return withTime ? text + " " + time(local) : text;
    }
}
