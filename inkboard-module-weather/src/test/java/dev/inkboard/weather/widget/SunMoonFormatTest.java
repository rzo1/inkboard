package dev.inkboard.weather.widget;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class SunMoonFormatTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void timesAreRoundedToTheNearestMinute() {
        assertThat(SunMoonFormat.time(ZonedDateTime.parse("2026-12-21T08:15:03+01:00[Europe/Berlin]")))
                .isEqualTo("08:15");
        assertThat(SunMoonFormat.time(ZonedDateTime.parse("2026-12-21T16:27:52+01:00[Europe/Berlin]")))
                .isEqualTo("16:28");
        assertThat(SunMoonFormat.time(ZonedDateTime.parse("2026-12-21T23:59:45+01:00[Europe/Berlin]")))
                .isEqualTo("00:00");
    }

    @Test
    void durations() {
        assertThat(SunMoonFormat.duration(Duration.parse("PT8H12M51S"))).isEqualTo("8 h 13 min");
        assertThat(SunMoonFormat.duration(Duration.ofHours(24))).isEqualTo("24 h");
        assertThat(SunMoonFormat.duration(Duration.ZERO)).isEqualTo("0 min");
        assertThat(SunMoonFormat.duration(Duration.ofMinutes(45))).isEqualTo("45 min");
        assertThat(SunMoonFormat.duration(Duration.parse("PT16H59M50S"))).isEqualTo("17 h");
    }

    @Test
    void changes() {
        assertThat(SunMoonFormat.change(Duration.ofSeconds(65))).isEqualTo("+1 min");
        assertThat(SunMoonFormat.change(Duration.ofSeconds(-218))).isEqualTo("-4 min");
        assertThat(SunMoonFormat.change(Duration.ofSeconds(12))).isEqualTo("+12 s");
        assertThat(SunMoonFormat.change(Duration.ofSeconds(-5))).isEqualTo("-5 s");
        assertThat(SunMoonFormat.change(Duration.ofMillis(400))).isEqualTo("±0 min");
    }

    @Test
    void percentAndDates() {
        assertThat(SunMoonFormat.percent(0.7313)).isEqualTo("73");
        assertThat(SunMoonFormat.percent(0.9988)).isEqualTo("100");
        assertThat(SunMoonFormat.percent(-0.0001)).isEqualTo("0");
        Instant full = Instant.parse("2026-12-24T01:28:09Z");
        assertThat(SunMoonFormat.date(full, BERLIN, Locale.GERMANY, false)).isEqualTo("Do 24.12.");
        assertThat(SunMoonFormat.date(full, BERLIN, Locale.UK, false)).isEqualTo("Thu 24 Dec");
        assertThat(SunMoonFormat.date(full, BERLIN, Locale.GERMANY, true)).isEqualTo("Do 24.12. 02:28");
    }
}
