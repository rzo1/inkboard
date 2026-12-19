package dev.inkboard.weather.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.icon.WeatherCondition;
import dev.inkboard.weather.icon.WeatherIcon;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class WeatherFormatTest {

    private static final Locale DE = Locale.GERMANY;
    private static final Locale EN = Locale.UK;

    @Test
    void temperaturesAreWholeDegreesWithoutMinusZero() {
        assertThat(WeatherFormat.degrees(7.4)).isEqualTo("7°");
        assertThat(WeatherFormat.degrees(-0.4)).isEqualTo("0°");
        assertThat(WeatherFormat.degrees(-2.6)).isEqualTo("-3°");
        assertThat(WeatherFormat.celsius(12.5)).isEqualTo("13 °C");
        assertThat(WeatherFormat.celsius(-0.2)).isEqualTo("0 °C");
    }

    @Test
    void unitsAreKmhAndMmWithTheLocalesDecimalSeparator() {
        assertThat(WeatherFormat.kmh(11.52)).isEqualTo("12 km/h");
        assertThat(WeatherFormat.mm(0.4, DE)).isEqualTo("0,4 mm");
        assertThat(WeatherFormat.mm(0.4, EN)).isEqualTo("0.4 mm");
        assertThat(WeatherFormat.mm(0, DE)).isEqualTo("0,0 mm");
        assertThat(WeatherFormat.mm(12.34, DE)).isEqualTo("12 mm");
        assertThat(WeatherFormat.percent(39.6)).isEqualTo("40 %");
    }

    @Test
    void compassPointsInBothLanguages() {
        assertThat(WeatherFormat.compass(0, DE)).isEqualTo("N");
        assertThat(WeatherFormat.compass(45, DE)).isEqualTo("NO");
        assertThat(WeatherFormat.compass(45, EN)).isEqualTo("NE");
        assertThat(WeatherFormat.compass(90, DE)).isEqualTo("O");
        assertThat(WeatherFormat.compass(90, EN)).isEqualTo("E");
        assertThat(WeatherFormat.compass(315, DE)).isEqualTo("NW");
        assertThat(WeatherFormat.compass(350, EN)).isEqualTo("N");
        assertThat(WeatherFormat.compass(360, EN)).isEqualTo("N");
    }

    @Test
    void datesAndDays() {
        LocalDate monday = LocalDate.of(2026, 12, 7);
        assertThat(WeatherFormat.weekday(DayOfWeek.MONDAY, DE)).isEqualTo("Mo");
        assertThat(WeatherFormat.weekday(DayOfWeek.MONDAY, EN)).isEqualTo("Mon");
        assertThat(WeatherFormat.date(monday, DE)).isEqualTo("07.12.");
        assertThat(WeatherFormat.date(monday, EN)).isEqualTo("7 Dec");
        assertThat(WeatherFormat.dayLabel(monday, monday, DE)).isEqualTo("Heute");
        assertThat(WeatherFormat.dayLabel(monday, monday, EN)).isEqualTo("Today");
        assertThat(WeatherFormat.dayLabel(monday, monday.minusDays(1), DE)).isEqualTo("Mo");
        assertThat(WeatherFormat.time(ZonedDateTime.of(2026, 12, 7, 6, 0, 0, 0, ZoneId.of("Europe/Berlin"))))
                .isEqualTo("06:00");
    }

    @Test
    void everyConditionHasANameInBothLanguages() {
        for (WeatherIcon icon : WeatherIcon.values()) {
            assertThat(WeatherFormat.condition(icon, DE)).doesNotContain("??");
            assertThat(WeatherFormat.condition(icon, EN)).doesNotContain("??");
        }
        assertThat(WeatherFormat.condition(WeatherIcon.CLEAR_DAY, DE)).isEqualTo("Sonnig");
        assertThat(WeatherFormat.condition(WeatherIcon.CLEAR_NIGHT, DE)).isEqualTo("Klar");
        assertThat(WeatherFormat.condition(WeatherIcon.of(WeatherCondition.RAIN_LIGHT, true), EN))
                .isEqualTo("Light rain");
    }
}
