package dev.inkboard.weather.sun;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class MoonPhaseTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void theEightNamesThroughDecember2026InBerlin() {
        // new 9 Dec 01:52 CET, first quarter 17 Dec 06:43, full 24 Dec 02:28, last quarter 30 Dec 19:59
        assertPhase("2026-12-08", MoonPhase.WANING_CRESCENT);
        assertPhase("2026-12-09", MoonPhase.NEW_MOON);
        assertPhase("2026-12-12", MoonPhase.WAXING_CRESCENT);
        assertPhase("2026-12-17", MoonPhase.FIRST_QUARTER);
        assertPhase("2026-12-19", MoonPhase.WAXING_GIBBOUS);
        assertPhase("2026-12-24", MoonPhase.FULL_MOON);
        assertPhase("2026-12-27", MoonPhase.WANING_GIBBOUS);
        assertPhase("2026-12-30", MoonPhase.LAST_QUARTER);
        assertPhase("2027-01-03", MoonPhase.WANING_CRESCENT);
    }

    @Test
    void thePrincipalPhaseNamesTheWholeLocalDay() {
        // full moon 2026-12-24 01:28 UTC: all of the 24th is "Vollmond", also late in the evening
        assertThat(MoonPhase.of(LocalDate.of(2026, 12, 24).atTime(23, 59).atZone(BERLIN).toInstant(), BERLIN))
                .isEqualTo(MoonPhase.FULL_MOON);
        assertThat(MoonPhase.of(LocalDate.of(2026, 12, 24).atStartOfDay(BERLIN).toInstant(), BERLIN))
                .isEqualTo(MoonPhase.FULL_MOON);
    }

    @Test
    void theTimeZoneDecidesTheDay() {
        // new moon 2026-12-09 00:52 UTC is still 8 December in New York
        Instant evening = Instant.parse("2026-12-09T00:00:00Z");
        assertThat(MoonPhase.of(evening, ZoneId.of("America/New_York"))).isEqualTo(MoonPhase.NEW_MOON);
        assertThat(MoonPhase.of(Instant.parse("2026-12-08T12:00:00Z"), BERLIN)).isEqualTo(MoonPhase.WANING_CRESCENT);
    }

    private static void assertPhase(String date, MoonPhase expected) {
        Instant noon = LocalDate.parse(date).atTime(LocalTime.NOON).atZone(BERLIN).toInstant();
        assertThat(MoonPhase.of(noon, BERLIN)).as(date).isEqualTo(expected);
    }
}
