package dev.inkboard.waste.widget;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.i18n.Messages;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Texts of the waste module ({@code dev/inkboard/waste/messages_*.properties}). */
public final class WasteMessages {

    private static final Messages MESSAGES =
            Messages.load("dev/inkboard/waste/messages", WasteMessages.class.getClassLoader());

    /** Failure categories with a text ({@code failure.<CODE>}). */
    private static final Set<String> FAILURES = Set.of("BLOCKED_URL", "REDIRECT", "UNAUTHORIZED", "FORBIDDEN",
            "NOT_FOUND", "HTTP_STATUS", "TOO_LARGE", "TIMEOUT", "NETWORK", "INVALID_RESPONSE", "EMPTY_FEED", "INTERRUPTED", "BUSY",
            "INTERNAL");

    private WasteMessages() {
    }

    public static LocalizedText text(String key) {
        return MESSAGES.text(key);
    }

    public static String get(Locale locale, String key, Object... args) {
        return MESSAGES.get(locale, key, args);
    }

    /** "Server nicht erreichbar" / "Server not reachable"; unknown codes count as internal. */
    public static LocalizedText failure(String code) {
        return text("failure." + (code != null && FAILURES.contains(code) ? code : "INTERNAL"));
    }

    /** "Mo 22.12." / "Mon 22 Dec". */
    public static String dateShort(LocalDate date, Locale locale) {
        String weekday = get(locale, "day." + date.getDayOfWeek().getValue());
        // numbers as text: MessageFormat would localize them
        return get(locale, "date.short", weekday, two(date.getDayOfMonth()), two(date.getMonthValue()),
                Integer.toString(date.getDayOfMonth()), get(locale, "month." + date.getMonthValue()));
    }

    /** "22.12." / "22 Dec": the date without the weekday. */
    public static String dateNumeric(LocalDate date, Locale locale) {
        return get(locale, "date.numeric", get(locale, "day." + date.getDayOfWeek().getValue()),
                two(date.getDayOfMonth()), two(date.getMonthValue()), Integer.toString(date.getDayOfMonth()),
                get(locale, "month." + date.getMonthValue()));
    }

    /**
     * The whole forms of a day label, longest first, for narrow widgets: "Heute" / "Morgen" alone (a relative day
     * is never shortened), otherwise "Mo 22.12." → "22.12." → "Mo" ("Mon 22 Dec" → "22 Dec" → "Mon").
     */
    public static List<String> dayForms(LocalDate date, LocalDate today, Locale locale) {
        if (date.equals(today) || date.equals(today.plusDays(1))) {
            return List.of(relativeDay(date, today, locale));
        }
        return List.of(dateShort(date, locale), dateNumeric(date, locale),
                get(locale, "day." + date.getDayOfWeek().getValue()));
    }

    /** "Heute" / "Morgen" / {@link #dateShort}. */
    public static String relativeDay(LocalDate date, LocalDate today, Locale locale) {
        if (date.equals(today)) {
            return get(locale, "today");
        }
        if (date.equals(today.plusDays(1))) {
            return get(locale, "tomorrow");
        }
        return dateShort(date, locale);
    }

    private static String two(int value) {
        return value < 10 ? "0" + value : Integer.toString(value);
    }
}
