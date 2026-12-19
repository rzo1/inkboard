package dev.inkboard.transit.commute;

import java.time.DayOfWeek;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Locale;

/** Compact labels such as "Mo 06:30" (German) or "Mon 06:30" (English) for the "next window" display. */
public final class WindowLabels {

    private static final String[] GERMAN_DAYS = {"Mo", "Di", "Mi", "Do", "Fr", "Sa", "So"};
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    private WindowLabels() {
    }

    /** Weekday abbreviation plus 24 h time, e.g. "Mo 06:30"; German for {@code de}, English otherwise. */
    public static String compact(ZonedDateTime start, Locale locale) {
        return dayAbbreviation(start.getDayOfWeek(), locale) + " " + TIME.format(start);
    }

    static String dayAbbreviation(DayOfWeek day, Locale locale) {
        if (locale != null && "de".equals(locale.getLanguage())) {
            return GERMAN_DAYS[day.getValue() - 1];
        }
        return day.getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
    }
}
