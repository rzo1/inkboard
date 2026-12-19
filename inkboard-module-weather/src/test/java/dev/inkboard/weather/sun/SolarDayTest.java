package dev.inkboard.weather.sun;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The sun part of the sun &amp; moon widget ({@link SolarPosition#day}) against reference values for Lauffen am
 * Neckar (49.076 N, 9.146 E): sunrise/sunset of the NOAA Solar Calculator (sun's centre at -0.833°), civil twilight
 * at -6°; the seconds come from an independent ephemeris (PyEphem 4.2, VSOP87, sun's centre, no refraction model
 * beyond the horizon angle) that agrees with NOAA's minute values. Tolerance ±2 min as required.
 */
class SolarDayTest {

    private static final double LAT = 49.076;
    private static final double LON = 9.146;
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final ZoneId OSLO = ZoneId.of("Europe/Oslo");
    private static final double TROMSO_LAT = 69.65;
    private static final double TROMSO_LON = 18.96;

    @Test
    void lauffenAtTheWinterSolstice2026() {
        SolarPosition.SunDay day = SolarPosition.day(LocalDate.of(2026, 12, 21), BERLIN, LAT, LON);
        assertNear(day.sunrise(), "2026-12-21T08:15:03", 2);
        assertNear(day.sunset(), "2026-12-21T16:27:52", 2);
        assertNear(day.dawn(), "2026-12-21T07:37:30", 2);
        assertNear(day.dusk(), "2026-12-21T17:05:24", 2);
        assertNear(Optional.of(day.noon()), "2026-12-21T12:21:28", 1);
        assertThat(day.dayLength().orElseThrow()).isBetween(Duration.parse("PT8H11M"), Duration.parse("PT8H15M"));
        assertThat(day.polar()).isFalse();
    }

    @Test
    void lauffenAtTheSummerSolstice2027() {
        SolarPosition.SunDay day = SolarPosition.day(LocalDate.of(2027, 6, 21), BERLIN, LAT, LON);
        assertNear(day.sunrise(), "2027-06-21T05:18:39", 2);
        assertNear(day.sunset(), "2027-06-21T21:31:41", 2);
        assertNear(day.dawn(), "2027-06-21T04:35:38", 2);
        assertNear(day.dusk(), "2027-06-21T22:14:43", 2);
        assertNear(Optional.of(day.noon()), "2027-06-21T13:25:10", 1);
        assertThat(day.sunrise().orElseThrow().getOffset().getTotalSeconds()).isEqualTo(2 * 3600);
    }

    @Test
    void springForwardDayHas23HoursButTheDayLengthIsNotShortened() {
        // 2026-03-29: 02:00 CET -> 03:00 CEST; sunrise after the switch
        SolarPosition.SunDay before = SolarPosition.day(LocalDate.of(2026, 3, 28), BERLIN, LAT, LON);
        SolarPosition.SunDay day = SolarPosition.day(LocalDate.of(2026, 3, 29), BERLIN, LAT, LON);
        assertNear(before.sunrise(), "2026-03-28T06:09:37", 2);
        assertNear(day.sunrise(), "2026-03-29T07:07:30", 2);
        assertNear(day.sunset(), "2026-03-29T19:49:45", 2);
        assertThat(day.sunrise().orElseThrow().getOffset().getTotalSeconds()).isEqualTo(2 * 3600);
        assertThat(before.sunrise().orElseThrow().getOffset().getTotalSeconds()).isEqualTo(3600);
        // wall clock: about one hour later; real day length: about 3.6 min longer (not 56 min shorter)
        Duration change = day.dayLength().orElseThrow().minus(before.dayLength().orElseThrow());
        assertThat(change).isBetween(Duration.ofMinutes(3), Duration.ofMinutes(4));
    }

    @Test
    void fallBackDayHas25HoursButTheDayLengthIsNotLengthened() {
        // 2026-10-25: 03:00 CEST -> 02:00 CET
        SolarPosition.SunDay before = SolarPosition.day(LocalDate.of(2026, 10, 24), BERLIN, LAT, LON);
        SolarPosition.SunDay day = SolarPosition.day(LocalDate.of(2026, 10, 25), BERLIN, LAT, LON);
        assertNear(before.sunset(), "2026-10-24T18:16:34", 2);
        assertNear(day.sunrise(), "2026-10-25T06:59:30", 2);
        assertNear(day.sunset(), "2026-10-25T17:14:45", 2);
        assertNear(day.dawn(), "2026-10-25T06:26:51", 2);
        assertThat(day.sunrise().orElseThrow().getOffset().getTotalSeconds()).isEqualTo(3600);
        Duration change = day.dayLength().orElseThrow().minus(before.dayLength().orElseThrow());
        assertThat(change).isBetween(Duration.ofMinutes(-4), Duration.ofMinutes(-3));
    }

    @Test
    void polarNightInTromsoStillHasCivilTwilight() {
        SolarPosition.SunDay day = SolarPosition.day(LocalDate.of(2026, 12, 21), OSLO, TROMSO_LAT, TROMSO_LON);
        assertThat(day.sunrise()).isEmpty();
        assertThat(day.sunset()).isEmpty();
        assertThat(day.polar()).isTrue();
        assertThat(day.polarDay()).isFalse();
        assertThat(day.dayLength()).contains(Duration.ZERO);
        assertNear(day.dawn(), "2026-12-21T09:31:15", 3);
        assertNear(day.dusk(), "2026-12-21T13:53:07", 3);
        assertNear(Optional.of(day.noon()), "2026-12-21T11:42:11", 1);
    }

    @Test
    void polarDayInTromsoHasNoSunsetAndNoTwilight() {
        SolarPosition.SunDay day = SolarPosition.day(LocalDate.of(2027, 6, 21), OSLO, TROMSO_LAT, TROMSO_LON);
        assertThat(day.polar()).isTrue();
        assertThat(day.polarDay()).isTrue();
        assertThat(day.dayLength()).contains(Duration.ofHours(24));
        assertThat(day.dawn()).isEmpty();
        assertThat(day.dusk()).isEmpty();
    }

    @Test
    void everyDayOfTheYearAtHighLatitudesComputesWithoutError() {
        // through the polar seasons and both DST switches: never an exception, never a sunset before the sunrise
        for (double lat : new double[] {TROMSO_LAT, 78.22, -77.85, 66.5}) {
            for (LocalDate date = LocalDate.of(2026, 1, 1); date.getYear() == 2026; date = date.plusDays(1)) {
                SolarPosition.SunDay day = SolarPosition.day(date, OSLO, lat, TROMSO_LON);
                if (day.sunrise().isPresent() && day.sunset().isPresent()) {
                    assertThat(day.sunset().get()).as("%s at %s", date, lat).isAfter(day.sunrise().get());
                }
                day.dayLength().ifPresent(length -> assertThat(length).isBetween(Duration.ZERO, Duration.ofHours(24)));
            }
        }
    }

    @Test
    void southernHemisphereSydney() {
        SolarPosition.SunDay day = SolarPosition.day(LocalDate.of(2026, 12, 21), ZoneId.of("Australia/Sydney"),
                -33.87, 151.21);
        assertNear(day.sunrise(), "2026-12-21T05:40:38", 2);
        assertNear(day.sunset(), "2026-12-21T20:05:24", 2);
    }

    @Test
    void theSunsApparentLongitudeAtTheSolsticesAndEquinox() {
        // June solstice 2027-06-21 14:11 UTC (λ = 90°), December solstice 2026-12-21 20:50 UTC (λ = 270°)
        assertThat(SolarPosition.apparentLongitudeDegrees(java.time.Instant.parse("2027-06-21T14:11:00Z")))
                .isCloseTo(90, org.assertj.core.api.Assertions.within(0.02));
        assertThat(SolarPosition.apparentLongitudeDegrees(java.time.Instant.parse("2026-12-21T20:50:00Z")))
                .isCloseTo(270, org.assertj.core.api.Assertions.within(0.02));
    }

    private static void assertNear(Optional<ZonedDateTime> actual, String expectedLocal, int toleranceMinutes) {
        assertThat(actual).as("expected about %s", expectedLocal).isPresent();
        ZonedDateTime expected = LocalDateTime.parse(expectedLocal).atZone(actual.get().getZone());
        assertThat(Math.abs(Duration.between(expected, actual.get()).toSeconds()))
                .as("%s vs %s", actual.get(), expectedLocal).isLessThanOrEqualTo(toleranceMinutes * 60L);
    }
}
