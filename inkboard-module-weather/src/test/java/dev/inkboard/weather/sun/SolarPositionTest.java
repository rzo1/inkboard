package dev.inkboard.weather.sun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

class SolarPositionTest {

    private static final double BERLIN_LAT = 52.52;
    private static final double BERLIN_LON = 13.405;
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    /**
     * Reference times for Berlin (published almanac values, e.g. timeanddate.com / NOAA solar calculator,
     * rounded to the minute).
     */
    @Test
    void berlinSunriseAndSunsetAtTheSolstices() {
        assertSunTimes(LocalDate.of(2026, 6, 21), "04:43", "21:33");
        assertSunTimes(LocalDate.of(2026, 12, 21), "08:15", "15:54");
    }

    @Test
    void berlinAtTheEquinoxFromFirstPrinciples() {
        // At the equinox the day is a little longer than 12 h (refraction and the sun's radius add about
        // 4 min per event at 52.5° N), and solar noon is 12:00 - 4 min/° * 13.405° + 7.5 min (equation of
        // time in late March) = about 11:14 UTC = 12:14 CET.
        SolarPosition.SunTimes t = SolarPosition.sunTimes(LocalDate.of(2026, 3, 20), BERLIN, BERLIN_LAT, BERLIN_LON);
        ZonedDateTime rise = t.sunrise().orElseThrow();
        ZonedDateTime set = t.sunset().orElseThrow();
        Duration day = Duration.between(rise, set);
        assertThat(day.toMinutes()).isBetween(12 * 60L + 5, 12 * 60L + 15);
        ZonedDateTime noon = rise.plus(day.dividedBy(2));
        assertCloseTo(noon, "12:14", 2);
    }

    @Test
    void sunTimesAreInTheRequestedZoneAcrossDst() {
        // 2026-03-29 is the spring-forward day in Europe/Berlin; sunrise is after the switch (CEST)
        SolarPosition.SunTimes t = SolarPosition.sunTimes(LocalDate.of(2026, 3, 29), BERLIN, BERLIN_LAT, BERLIN_LON);
        assertThat(t.sunrise().orElseThrow().getOffset().getTotalSeconds()).isEqualTo(2 * 3600);
        assertThat(t.sunrise().orElseThrow().toLocalDate()).isEqualTo(LocalDate.of(2026, 3, 29));
        assertCloseTo(t.sunrise().orElseThrow(), "06:46", 3);
    }

    @Test
    void solarNoonElevationAtTheSummerSolstice() {
        // max elevation = 90 - latitude + 23.44 (declination at the solstice)
        double max = 0;
        Instant start = Instant.parse("2026-06-21T10:00:00Z");
        for (int m = 0; m < 180; m++) {
            max = Math.max(max, SolarPosition.elevationDegrees(BERLIN_LAT, BERLIN_LON, start.plusSeconds(60L * m)));
        }
        assertThat(max).isCloseTo(90 - BERLIN_LAT + 23.44, within(0.1));
    }

    @Test
    void daylightFlagMatchesSunriseAndSunset() {
        LocalDate date = LocalDate.of(2026, 12, 21);
        SolarPosition.SunTimes t = SolarPosition.sunTimes(date, BERLIN, BERLIN_LAT, BERLIN_LON);
        Instant rise = t.sunrise().orElseThrow().toInstant();
        Instant set = t.sunset().orElseThrow().toInstant();

        assertThat(SolarPosition.isDaylight(BERLIN_LAT, BERLIN_LON, rise.minusSeconds(120))).isFalse();
        assertThat(SolarPosition.isDaylight(BERLIN_LAT, BERLIN_LON, rise.plusSeconds(120))).isTrue();
        assertThat(SolarPosition.isDaylight(BERLIN_LAT, BERLIN_LON, set.minusSeconds(120))).isTrue();
        assertThat(SolarPosition.isDaylight(BERLIN_LAT, BERLIN_LON, set.plusSeconds(120))).isFalse();
        assertThat(SolarPosition.isDaylight(BERLIN_LAT, BERLIN_LON, Instant.parse("2026-12-21T11:00:00Z"))).isTrue();
        assertThat(SolarPosition.isDaylight(BERLIN_LAT, BERLIN_LON, Instant.parse("2026-12-21T23:00:00Z"))).isFalse();
    }

    @Test
    void polarDayAndPolarNight() {
        // Tromsø, 69.65 N
        SolarPosition.SunTimes winter = SolarPosition.sunTimes(LocalDate.of(2026, 12, 21), ZoneId.of("Europe/Oslo"),
                69.65, 18.96);
        assertThat(winter.sunrise()).isEmpty();
        assertThat(winter.sunset()).isEmpty();
        assertThat(winter.polarDay()).isFalse();

        SolarPosition.SunTimes summer = SolarPosition.sunTimes(LocalDate.of(2026, 6, 21), ZoneId.of("Europe/Oslo"),
                69.65, 18.96);
        assertThat(summer.sunrise()).isEmpty();
        assertThat(summer.polarDay()).isTrue();
        assertThat(SolarPosition.isDaylight(69.65, 18.96, Instant.parse("2026-06-21T23:00:00Z"))).isTrue();
    }

    @Test
    void southernHemisphereAndWesternLongitudes() {
        // Sydney, 2026-12-21: sunrise about 05:41, sunset about 20:05 (AEDT)
        SolarPosition.SunTimes sydney = SolarPosition.sunTimes(LocalDate.of(2026, 12, 21),
                ZoneId.of("Australia/Sydney"), -33.87, 151.21);
        assertCloseTo(sydney.sunrise().orElseThrow(), "05:41", 4);
        assertCloseTo(sydney.sunset().orElseThrow(), "20:05", 4);
        // New York, 2026-06-21: sunrise about 05:25, sunset about 20:31 (EDT)
        SolarPosition.SunTimes ny = SolarPosition.sunTimes(LocalDate.of(2026, 6, 21), ZoneId.of("America/New_York"),
                40.71, -74.01);
        assertCloseTo(ny.sunrise().orElseThrow(), "05:25", 4);
        assertCloseTo(ny.sunset().orElseThrow(), "20:31", 4);
    }

    private static void assertSunTimes(LocalDate date, String sunrise, String sunset) {
        SolarPosition.SunTimes t = SolarPosition.sunTimes(date, BERLIN, BERLIN_LAT, BERLIN_LON);
        assertCloseTo(t.sunrise().orElseThrow(), sunrise, 2);
        assertCloseTo(t.sunset().orElseThrow(), sunset, 2);
    }

    private static void assertCloseTo(ZonedDateTime actual, String expectedLocalTime, int toleranceMinutes) {
        ZonedDateTime expected = actual.with(LocalTime.parse(expectedLocalTime));
        assertThat(Math.abs(Duration.between(expected, actual).toSeconds()))
                .as("%s vs %s", actual, expectedLocalTime)
                .isLessThanOrEqualTo(toleranceMinutes * 60L);
    }
}
