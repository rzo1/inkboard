package dev.inkboard.weather.sun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Illuminated fraction, waxing/waning and moonrise/moonset against an independent ephemeris (PyEphem 4.2, ELP
 * 2000-82b; moonrise/moonset with the upper limb at -34' and topocentric parallax, the standard definition, the same
 * as USNO's tables to the minute) for Lauffen am Neckar and Tromsø.
 */
class LunarPositionTest {

    private static final double LAT = 49.076;
    private static final double LON = 9.146;
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final ZoneId OSLO = ZoneId.of("Europe/Oslo");

    @Test
    void illuminatedFraction() {
        assertThat(LunarPosition.illuminatedFraction(Instant.parse("2026-12-19T12:00:00Z")))
                .isCloseTo(0.7313, within(0.01));
        assertThat(LunarPosition.illuminatedFraction(Instant.parse("2026-12-24T01:28:00Z"))).isGreaterThan(0.995);
        assertThat(LunarPosition.illuminatedFraction(Instant.parse("2026-12-09T12:00:00Z"))).isLessThan(0.01);
        assertThat(LunarPosition.illuminatedFraction(Instant.parse("2026-12-17T05:42:00Z")))
                .isCloseTo(0.5, within(0.01));
        assertThat(LunarPosition.illuminatedFraction(Instant.parse("2026-12-30T19:00:00Z")))
                .isCloseTo(0.5, within(0.01));
    }

    @Test
    void waxingFromNewToFullMoon() {
        assertThat(LunarPosition.waxing(Instant.parse("2026-12-10T00:00:00Z"))).isTrue();
        assertThat(LunarPosition.waxing(Instant.parse("2026-12-23T23:00:00Z"))).isTrue();
        assertThat(LunarPosition.waxing(Instant.parse("2026-12-24T04:00:00Z"))).isFalse();
        assertThat(LunarPosition.waxing(Instant.parse("2027-01-07T18:00:00Z"))).isFalse();
        assertThat(LunarPosition.elongationDegrees(Instant.parse("2026-12-17T05:42:36Z"))).isCloseTo(90, within(0.5));
        assertThat(LunarPosition.elongationDegrees(Instant.parse("2026-12-24T01:28:09Z"))).isCloseTo(180, within(0.5));
    }

    @Test
    void moonriseAndMoonsetInLauffen() {
        assertTimes(LocalDate.of(2026, 12, 19), "2026-12-19T12:51:23", "2026-12-19T02:30:04");
        assertTimes(LocalDate.of(2026, 12, 24), "2026-12-24T16:43:58", "2026-12-24T09:02:36");
        assertTimes(LocalDate.of(2026, 12, 9), "2026-12-09T08:56:54", "2026-12-09T16:14:10");
    }

    @Test
    void aDayWithoutMoonriseAndADayWithoutMoonset() {
        LunarPosition.MoonTimes noRise = LunarPosition.moonTimes(LocalDate.of(2026, 12, 30), BERLIN, LAT, LON);
        assertThat(noRise.rise()).isEmpty();
        assertNear(noRise.set(), "2026-12-30T11:34:39");
        assertThat(noRise.alwaysUp()).isFalse();
        // the rises around it: 23:47 the day before, 01:02 the day after
        assertNear(LunarPosition.moonTimes(LocalDate.of(2026, 12, 29), BERLIN, LAT, LON).rise(), "2026-12-29T23:47:34");
        assertNear(LunarPosition.moonTimes(LocalDate.of(2026, 12, 31), BERLIN, LAT, LON).rise(), "2026-12-31T01:02:34");

        LunarPosition.MoonTimes noSet = LunarPosition.moonTimes(LocalDate.of(2027, 1, 14), BERLIN, LAT, LON);
        assertThat(noSet.set()).isEmpty();
        assertNear(noSet.rise(), "2027-01-14T10:39:31");
    }

    @Test
    void theFallBackDayIsScannedForAll25Hours() {
        LunarPosition.MoonTimes times = LunarPosition.moonTimes(LocalDate.of(2026, 10, 25), BERLIN, LAT, LON);
        assertNear(times.rise(), "2026-10-25T16:29:51");
        assertNear(times.set(), "2026-10-25T06:04:40");
        LunarPosition.MoonTimes spring = LunarPosition.moonTimes(LocalDate.of(2026, 3, 29), BERLIN, LAT, LON);
        spring.rise().ifPresent(rise -> assertThat(rise.toLocalDate()).isEqualTo(LocalDate.of(2026, 3, 29)));
        spring.set().ifPresent(set -> assertThat(set.toLocalDate()).isEqualTo(LocalDate.of(2026, 3, 29)));
    }

    @Test
    void inTromsoTheMoonStaysUpOrDownForDays() {
        // around the full moon of 24 December the moon is circumpolar in Tromsø, around 7 January it never rises
        for (int day = 22; day <= 24; day++) {
            LunarPosition.MoonTimes times = LunarPosition.moonTimes(LocalDate.of(2026, 12, day), OSLO, 69.65, 18.96);
            assertThat(times.rise()).isEmpty();
            assertThat(times.set()).isEmpty();
            assertThat(times.alwaysUp()).as("Dec %d", day).isTrue();
        }
        LunarPosition.MoonTimes down = LunarPosition.moonTimes(LocalDate.of(2027, 1, 6), OSLO, 69.65, 18.96);
        assertThat(down.rise()).isEmpty();
        assertThat(down.set()).isEmpty();
        assertThat(down.alwaysUp()).isFalse();
    }

    @Test
    void siderealTime() {
        // Meeus example 12.a: 1987-04-10 0h UT, GMST 13h10m46.3668s = 197.693195°
        assertThat(LunarPosition.greenwichSiderealDegrees(Instant.parse("1987-04-10T00:00:00Z")))
                .isCloseTo(197.693195, within(0.0005));
    }

    @Test
    void moonPositionAgainstMeeusExample47a() {
        // Meeus example 47.a: 1992-04-12 0h TD, λ = 133.162655°, β = -3.229126° (full theory); the truncated
        // theory used here is good to a few arc minutes
        LunarPosition.Ecliptic ecl = LunarPosition.ecliptic(Instant.parse("1992-04-11T23:59:01Z"));
        assertThat(ecl.longitudeDeg()).isCloseTo(133.162655, within(0.1));
        assertThat(ecl.latitudeDeg()).isCloseTo(-3.229126, within(0.05));
    }

    private static void assertTimes(LocalDate date, String rise, String set) {
        LunarPosition.MoonTimes times = LunarPosition.moonTimes(date, BERLIN, LAT, LON);
        assertNear(times.rise(), rise);
        assertNear(times.set(), set);
    }

    private static void assertNear(Optional<ZonedDateTime> actual, String expectedLocal) {
        assertThat(actual).as("expected about %s", expectedLocal).isPresent();
        ZonedDateTime expected = LocalDateTime.parse(expectedLocal).atZone(actual.get().getZone());
        assertThat(Duration.between(expected, actual.get()).abs()).as("%s vs %s", actual.get(), expectedLocal)
                .isLessThanOrEqualTo(Duration.ofMinutes(4));
    }
}
