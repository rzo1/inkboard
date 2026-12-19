package dev.inkboard.todo.widget;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.i18n.Messages;
import java.time.LocalDate;
import java.util.Locale;

/** Texts of the TODO module ({@code dev/inkboard/todo/messages_*.properties}). */
public final class TodoMessages {

    private static final Messages MESSAGES =
            Messages.load("dev/inkboard/todo/messages", TodoMessages.class.getClassLoader());

    private TodoMessages() {
    }

    public static LocalizedText text(String key) {
        return MESSAGES.text(key);
    }

    public static String get(Locale locale, String key, Object... args) {
        return MESSAGES.get(locale, key, args);
    }

    /** "Fr 11.12." / "Fri 11 Dec". */
    public static String dateShort(LocalDate date, Locale locale) {
        // numbers as text: MessageFormat would group or localize them
        return get(locale, "date.short", dayShort(date, locale), two(date.getDayOfMonth()), two(date.getMonthValue()),
                get(locale, "month." + date.getMonthValue()));
    }

    /** "11.12." / "11 Dec": the short date without the weekday. */
    public static String dateNumeric(LocalDate date, Locale locale) {
        return get(locale, "date.numeric", dayShort(date, locale), two(date.getDayOfMonth()),
                two(date.getMonthValue()), get(locale, "month." + date.getMonthValue()));
    }

    /** "Fr" / "Fri". */
    public static String dayShort(LocalDate date, Locale locale) {
        return get(locale, "day." + date.getDayOfWeek().getValue());
    }

    static String two(int value) {
        return value < 10 ? "0" + value : Integer.toString(value);
    }
}
