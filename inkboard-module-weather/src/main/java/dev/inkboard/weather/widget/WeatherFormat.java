package dev.inkboard.weather.widget;

import dev.inkboard.weather.icon.WeatherIcon;
import java.text.NumberFormat;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Locale;

/** Number, unit and date texts of the weather widgets (°C, km/h, mm), German or English. */
public final class WeatherFormat {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_DE = DateTimeFormatter.ofPattern("dd.MM.", Locale.GERMAN);
    private static final DateTimeFormatter DATE_EN = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private WeatherFormat() {
    }

    static boolean english(Locale locale) {
        return locale != null && "en".equals(locale.getLanguage());
    }

    /** Whole degrees, never "-0": {@code "7°"}, {@code "-3°"}. */
    public static String degrees(double celsius) {
        long rounded = Math.round(celsius);
        return (rounded == 0 ? 0 : rounded) + "°";
    }

    /** {@code "7 °C"}. */
    public static String celsius(double celsius) {
        long rounded = Math.round(celsius);
        return (rounded == 0 ? 0 : rounded) + " °C";
    }

    /** {@code "12 km/h"}. */
    public static String kmh(double kmh) {
        return Math.round(kmh) + " km/h";
    }

    /** One decimal below 10 mm, whole millimetres above: {@code "0,4 mm"} / {@code "0.4 mm"}, {@code "12 mm"}. */
    public static String mm(double mm, Locale locale) {
        NumberFormat format = NumberFormat.getNumberInstance(english(locale) ? Locale.ENGLISH : Locale.GERMAN);
        format.setGroupingUsed(false);
        format.setMinimumFractionDigits(mm < 10 ? 1 : 0);
        format.setMaximumFractionDigits(mm < 10 ? 1 : 0);
        return format.format(mm) + " mm";
    }

    /** {@code "40 %"}. */
    public static String percent(double percent) {
        return Math.round(percent) + " %";
    }

    /** Eight-point compass direction the wind comes from ({@code "NW"}, German {@code "NO"} for north-east). */
    public static String compass(double degrees, Locale locale) {
        String[] points = WeatherMessages.get(locale, "compass").split(",");
        int index = (int) Math.floorMod(Math.round(degrees / 45.0), 8L);
        return points[index];
    }

    /** {@code "14:00"}. */
    public static String time(ZonedDateTime time) {
        return TIME.format(time);
    }

    /** Short weekday without a trailing dot: {@code "Mo"} / {@code "Mon"}. */
    public static String weekday(DayOfWeek day, Locale locale) {
        String name = day.getDisplayName(TextStyle.SHORT, english(locale) ? Locale.ENGLISH : Locale.GERMAN);
        return name.endsWith(".") ? name.substring(0, name.length() - 1) : name;
    }

    /** {@code "08.12."} / {@code "8 Dec"}. */
    public static String date(LocalDate date, Locale locale) {
        return (english(locale) ? DATE_EN : DATE_DE).format(date);
    }

    /** Day label: "Heute" / "Today" for today, otherwise the short weekday. */
    public static String dayLabel(LocalDate date, LocalDate today, Locale locale) {
        if (date.equals(today)) {
            return WeatherMessages.get(locale, "today");
        }
        return weekday(date.getDayOfWeek(), locale);
    }

    /** Name of the condition of an icon ("Leichter Regen", "Klar" at night). */
    public static String condition(WeatherIcon icon, Locale locale) {
        String key = "condition." + icon.condition().name();
        if (icon.isNight() && WeatherMessages.contains(key + ".night")) {
            key += ".night";
        }
        return WeatherMessages.get(locale, key);
    }
}
