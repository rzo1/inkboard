package dev.inkboard.mealplan.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

/** All expectations are for Europe/Berlin; no test depends on the JVM default zone. */
class MealWeeksTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private static Instant berlin(int y, int mo, int d, int h, int mi, int s) {
        return ZonedDateTime.of(y, mo, d, h, mi, s, 0, BERLIN).toInstant();
    }

    private static DateRange range(String start, String end) {
        return new DateRange(LocalDate.parse(start), LocalDate.parse(end));
    }

    @Test
    void justAfterMidnightOnMondayIsTheNewWeekInBerlinAlthoughItIsStillSundayInUtc() {
        Instant now = berlin(2026, 12, 7, 0, 0, 30); // = 2026-12-06T23:00:30Z, a Sunday in UTC

        assertThat(MealWeeks.currentWeek(now, BERLIN)).isEqualTo(range("2026-12-07", "2026-12-13"));
        assertThat(MealWeeks.isoWeek(now, BERLIN)).isEqualTo(IsoWeek.parse("2026-W50"));
        // the zone really matters: in UTC the same instant is still in the previous week
        assertThat(MealWeeks.currentWeek(now, ZoneOffset.UTC)).isEqualTo(range("2026-11-30", "2026-12-06"));
    }

    @Test
    void justBeforeMidnightOnSundayIsStillTheOldWeekInBerlinAlthoughItIsLaterInOtherZones() {
        Instant now = berlin(2026, 12, 13, 23, 59, 59);

        assertThat(MealWeeks.currentWeek(now, BERLIN)).isEqualTo(range("2026-12-07", "2026-12-13"));
        assertThat(MealWeeks.currentWeek(now.plusSeconds(1), BERLIN)).isEqualTo(range("2026-12-14", "2026-12-20"));
        assertThat(MealWeeks.currentWeek(now, ZoneId.of("Asia/Tokyo"))).isEqualTo(range("2026-12-14", "2026-12-20"));
    }

    @Test
    void mondayMidnightExactlyStartsTheWeek() {
        assertThat(MealWeeks.currentWeek(berlin(2026, 12, 7, 0, 0, 0), BERLIN))
                .isEqualTo(range("2026-12-07", "2026-12-13"));
        assertThat(MealWeeks.currentWeek(berlin(2026, 12, 7, 0, 0, 0).minusNanos(1), BERLIN))
                .isEqualTo(range("2026-11-30", "2026-12-06"));
    }

    @Test
    void yearBoundaryAndWeek53() {
        Instant newYear = berlin(2027, 1, 1, 0, 15, 0); // = 2026-12-31T23:15Z

        assertThat(MealWeeks.currentWeek(newYear, BERLIN)).isEqualTo(range("2026-12-28", "2027-01-03"));
        assertThat(MealWeeks.isoWeek(newYear, BERLIN)).isEqualTo(new IsoWeek(2026, 53));
        assertThat(MealWeeks.nextSevenDays(newYear, BERLIN)).isEqualTo(range("2027-01-01", "2027-01-07"));
        assertThat(MealWeeks.isoWeek(berlin(2027, 1, 4, 0, 0, 1), BERLIN)).isEqualTo(new IsoWeek(2027, 1));
        assertThat(MealWeeks.isoWeek(berlin(2027, 1, 3, 23, 59, 59), BERLIN)).isEqualTo(new IsoWeek(2026, 53));
    }

    @Test
    void springForwardWeekHas167HoursAndItsBoundariesAreStillMidnight() {
        // DST starts Sunday 2026-03-29 02:00 -> 03:00
        Instant sundayLate = berlin(2026, 3, 29, 23, 59, 59);
        DateRange week = MealWeeks.currentWeek(sundayLate, BERLIN);

        assertThat(week).isEqualTo(range("2026-03-23", "2026-03-29"));
        assertThat(week.duration(BERLIN)).isEqualTo(Duration.ofHours(167));
        assertThat(week.startInstant(BERLIN)).isEqualTo(Instant.parse("2026-03-22T23:00:00Z"));
        assertThat(week.endInstantExclusive(BERLIN)).isEqualTo(Instant.parse("2026-03-29T22:00:00Z"));
        // inside the skipped hour's neighbourhood
        assertThat(MealWeeks.currentWeek(Instant.parse("2026-03-29T01:30:00Z"), BERLIN)).isEqualTo(week);
        // just after midnight on the Monday after the switch (now UTC+2)
        assertThat(MealWeeks.currentWeek(berlin(2026, 3, 30, 0, 0, 30), BERLIN))
                .isEqualTo(range("2026-03-30", "2026-04-05"));
        assertThat(berlin(2026, 3, 30, 0, 0, 30)).isEqualTo(Instant.parse("2026-03-29T22:00:30Z"));
    }

    @Test
    void fallBackWeekHas169HoursAndTheRepeatedHourStaysOnSunday() {
        // DST ends Sunday 2026-10-25 03:00 -> 02:00
        DateRange week = MealWeeks.currentWeek(berlin(2026, 10, 19, 0, 0, 0), BERLIN);

        assertThat(week).isEqualTo(range("2026-10-19", "2026-10-25"));
        assertThat(week.duration(BERLIN)).isEqualTo(Duration.ofHours(169));
        LocalDateTime repeated = LocalDateTime.of(2026, 10, 25, 2, 30);
        Instant firstPass = OffsetDateTime.of(repeated, ZoneOffset.ofHours(2)).toInstant();
        Instant secondPass = OffsetDateTime.of(repeated, ZoneOffset.ofHours(1)).toInstant();
        assertThat(MealWeeks.currentWeek(firstPass, BERLIN)).isEqualTo(week);
        assertThat(MealWeeks.currentWeek(secondPass, BERLIN)).isEqualTo(week);
        assertThat(MealWeeks.currentWeek(berlin(2026, 10, 25, 23, 59, 59), BERLIN)).isEqualTo(week);
        assertThat(MealWeeks.currentWeek(berlin(2026, 10, 26, 0, 0, 0), BERLIN))
                .isEqualTo(range("2026-10-26", "2026-11-01"));
    }

    @Test
    void nextSevenDaysStartsToday() {
        assertThat(MealWeeks.nextSevenDays(berlin(2026, 12, 13, 23, 59, 59), BERLIN))
                .isEqualTo(range("2026-12-13", "2026-12-19"));
        assertThat(MealWeeks.nextSevenDays(berlin(2026, 12, 14, 0, 0, 0), BERLIN))
                .isEqualTo(range("2026-12-14", "2026-12-20"));
        assertThat(MealWeeks.nextSevenDays(berlin(2026, 3, 27, 12, 0, 0), BERLIN).duration(BERLIN))
                .isEqualTo(Duration.ofHours(167));
    }

    @Test
    void nullZoneMeansEuropeBerlin() {
        Instant now = berlin(2026, 12, 7, 0, 0, 30);
        assertThat(MealWeeks.currentWeek(now, null)).isEqualTo(MealWeeks.currentWeek(now, BERLIN));
        assertThat(MealWeeks.DEFAULT_ZONE).isEqualTo(BERLIN);
    }
}
