package dev.inkboard.mealplan.widget;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.i18n.Messages;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Message catalog of the meal plan module ({@code dev/inkboard/mealplan/messages_*.properties}). */
public final class MealPlanMessages {

    private static final Messages MESSAGES =
            Messages.load("dev/inkboard/mealplan/messages", MealPlanMessages.class.getClassLoader());

    private MealPlanMessages() {
    }

    public static String get(Locale locale, String key, Object... args) {
        return MESSAGES.get(locale, key, args);
    }

    public static LocalizedText text(String key) {
        return MESSAGES.text(key);
    }

    /** "Mi 09.12." / "Wed 09/12": weekday abbreviation from the catalog, date in the catalog's pattern. */
    public static String dayLabel(Locale locale, LocalDate date) {
        Locale effective = Messages.supported(locale);
        String day = get(effective, "day." + date.getDayOfWeek().name());
        return day + " " + shortDate(effective, date);
    }

    public static String shortDate(Locale locale, LocalDate date) {
        Locale effective = Messages.supported(locale);
        return DateTimeFormatter.ofPattern(get(effective, "date.pattern"), Locale.ROOT).format(date);
    }
}
