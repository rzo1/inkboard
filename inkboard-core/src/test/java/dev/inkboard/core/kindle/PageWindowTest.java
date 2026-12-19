package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** P2: windows in the target's local wall time, including the DST transitions of Europe/Berlin. */
class PageWindowTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Set<DayOfWeek> ALL = EnumSet.allOf(DayOfWeek.class);

    private static PageWindow window(String start, String end, Set<DayOfWeek> days) {
        return new PageWindow(PageWindow.parseTime(start, false), PageWindow.parseTime(end, true), days);
    }

    private static boolean activeAt(PageWindow window, String instant) {
        return window.activeAt(LocalDateTime.ofInstant(Instant.parse(instant), BERLIN));
    }

    @Test
    void startIsInclusiveAndEndExclusive() {
        PageWindow morning = window("06:00", "09:00", EnumSet.of(DayOfWeek.MONDAY));

        assertThat(morning.activeAt(LocalDateTime.parse("2026-12-07T05:59"))).isFalse();
        assertThat(morning.activeAt(LocalDateTime.parse("2026-12-07T06:00"))).isTrue();
        assertThat(morning.activeAt(LocalDateTime.parse("2026-12-07T08:59:59"))).isTrue();
        assertThat(morning.activeAt(LocalDateTime.parse("2026-12-07T09:00"))).isFalse();
        assertThat(morning.activeAt(LocalDateTime.parse("2026-12-08T07:00"))).as("Tuesday").isFalse();
    }

    @Test
    void overnightWindowsBelongToTheDayTheyStartOn() {
        PageWindow night = window("22:00", "02:00", EnumSet.of(DayOfWeek.FRIDAY));

        assertThat(night.activeAt(LocalDateTime.parse("2026-12-11T23:00"))).as("Friday night").isTrue();
        assertThat(night.activeAt(LocalDateTime.parse("2026-12-12T01:59"))).as("Saturday early, started Friday")
                .isTrue();
        assertThat(night.activeAt(LocalDateTime.parse("2026-12-12T02:00"))).isFalse();
        assertThat(night.activeAt(LocalDateTime.parse("2026-12-12T23:00"))).as("Saturday night").isFalse();
        assertThat(night.activeAt(LocalDateTime.parse("2026-12-11T01:00"))).as("Friday early, started Thursday")
                .isFalse();
    }

    @Test
    void endOfDayIs2400() {
        PageWindow evening = window("20:00", "24:00", EnumSet.of(DayOfWeek.SUNDAY));

        assertThat(evening.endMinute()).isEqualTo(1440);
        assertThat(evening.activeAt(LocalDateTime.parse("2026-12-06T23:59:59"))).isTrue();
        assertThat(evening.activeAt(LocalDateTime.parse("2026-12-07T00:00"))).isFalse();
        assertThatThrownBy(() -> PageWindow.parseTime("24:00", false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> window("08:00", "08:00", ALL)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> window("08:00", "09:00", Set.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PageWindow.parseTime("8:00", false)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aBoundaryInsideTheSkippedHourTakesEffectAtTheFirstInstantAfterTheGap() {
        // 2026-03-29 in Berlin: 02:00 CET jumps to 03:00 CEST (00:59:59Z -> 01:00Z)
        PageWindow startsInGap = window("02:30", "05:00", ALL);
        PageWindow endsInGap = window("01:00", "02:30", ALL);

        assertThat(activeAt(startsInGap, "2026-03-29T00:59:59Z")).as("01:59:59 CET").isFalse();
        assertThat(activeAt(startsInGap, "2026-03-29T01:00:00Z")).as("03:00 CEST, first instant after the gap")
                .isTrue();
        assertThat(activeAt(endsInGap, "2026-03-29T00:59:59Z")).isTrue();
        assertThat(activeAt(endsInGap, "2026-03-29T01:00:00Z")).isFalse();
    }

    @Test
    void duringTheRepeatedHourAWindowIsActiveInBothOccurrences() {
        // 2026-10-25 in Berlin: 03:00 CEST goes back to 02:00 CET; 02:15 happens at 00:15Z and 01:15Z
        PageWindow repeated = window("02:00", "02:30", ALL);
        ZonedDateTime first = ZonedDateTime.ofInstant(Instant.parse("2026-10-25T00:15:00Z"), BERLIN);
        ZonedDateTime second = ZonedDateTime.ofInstant(Instant.parse("2026-10-25T01:15:00Z"), BERLIN);
        assertThat(first.toLocalTime()).isEqualTo(second.toLocalTime());

        assertThat(activeAt(repeated, "2026-10-25T00:15:00Z")).isTrue();
        assertThat(activeAt(repeated, "2026-10-25T01:15:00Z")).isTrue();
        assertThat(activeAt(repeated, "2026-10-25T00:45:00Z")).as("02:45 CEST").isFalse();
        assertThat(activeAt(repeated, "2026-10-25T01:45:00Z")).as("02:45 CET").isFalse();
    }

    @Test
    void daysRoundTripThroughTheDatabaseFormat() {
        Set<DayOfWeek> weekdays = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);

        assertThat(PageWindow.formatDays(weekdays)).isEqualTo("MON,TUE,WED,THU,FRI");
        assertThat(PageWindow.parseDays("MON,TUE,WED,THU,FRI")).isEqualTo(weekdays);
        assertThatThrownBy(() -> PageWindow.parseDays("MO")).isInstanceOf(IllegalArgumentException.class);
    }
}
