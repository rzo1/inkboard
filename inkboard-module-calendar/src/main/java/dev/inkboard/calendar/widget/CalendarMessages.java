package dev.inkboard.calendar.widget;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.i18n.Messages;
import java.time.LocalDate;
import java.util.Locale;

/** Texts of the calendar widgets ({@code dev/inkboard/calendar/messages_*.properties}). */
public final class CalendarMessages {

    private static final Messages MESSAGES =
            Messages.load("dev/inkboard/calendar/messages", CalendarMessages.class.getClassLoader());

    private CalendarMessages() {
    }

    public static LocalizedText text(String key) {
        return MESSAGES.text(key);
    }

    public static String get(Locale locale, String key, Object... args) {
        return MESSAGES.get(locale, key, args);
    }

    /** Failure categories with a text ({@code failure.<CODE>}). */
    private static final java.util.Set<String> FAILURES = java.util.Set.of("BLOCKED_URL", "REDIRECT", "UNAUTHORIZED",
            "FORBIDDEN", "NOT_FOUND", "NOT_CALDAV", "HTTP_STATUS", "TOO_LARGE", "TIMEOUT", "NETWORK",
            "INVALID_RESPONSE", "INTERRUPTED", "BUSY", "INTERNAL");

    /** "Server nicht erreichbar" / "Server not reachable" for a failure code; unknown codes count as internal. */
    public static LocalizedText failure(String code) {
        return text("failure." + (code != null && FAILURES.contains(code) ? code : "INTERNAL"));
    }

    /** "Mo 08.12." / "Mon 8 Dec". */
    public static String dateShort(LocalDate date, Locale locale) {
        return format(locale, "date.short", date);
    }

    /** "Montag, 8. Dezember" / "Monday, 8 December". */
    public static String dateLong(LocalDate date, Locale locale) {
        return format(locale, "date.long", date);
    }

    /** Week column heading: "Mo 8." / "Mon 8". */
    public static String weekColumn(LocalDate date, Locale locale) {
        return format(locale, "date.weekColumn", date);
    }

    /** Day and month without weekday: "08.12." / "8 Dec". */
    public static String dayMonth(LocalDate date, Locale locale) {
        return format(locale, "date.dayMonth", date);
    }

    /** "Mo" / "Mon". */
    public static String dayShort(LocalDate date, Locale locale) {
        return get(locale, "day." + date.getDayOfWeek().getValue());
    }

    /** "Heute" / "Morgen" / {@link #dateShort}. */
    public static String relativeDay(LocalDate date, LocalDate today, Locale locale) {
        if (date.equals(today)) {
            return get(locale, "title.today");
        }
        if (date.equals(today.plusDays(1))) {
            return get(locale, "title.tomorrow");
        }
        return dateShort(date, locale);
    }

    private static String format(Locale locale, String key, LocalDate date) {
        String month = get(locale, "month." + date.getMonthValue());
        String shortMonth = month.length() <= 4 ? month : month.substring(0, 3);
        // numbers as text: MessageFormat would group or localize them
        return get(locale, key, get(locale, "day" + (key.equals("date.long") ? ".long." : ".")
                + date.getDayOfWeek().getValue()), two(date.getDayOfMonth()), two(date.getMonthValue()),
                Integer.toString(date.getDayOfMonth()), shortMonth, month);
    }

    private static String two(int value) {
        return value < 10 ? "0" + value : Integer.toString(value);
    }
}
