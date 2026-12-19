package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.schedule.RefreshWindow;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Refresh windows of modules compiled into device schedules, evaluated with the device's own cron logic. */
class WindowScheduleTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Set<DayOfWeek> WORKDAYS = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);

    private static CronSchedule compile(int baselineMinutes, List<RefreshWindow> windows) {
        String baseline = RefreshHintSchedule.expression(baselineMinutes * 60);
        assertThat(RefreshHintSchedule.periodMinutes(baselineMinutes * 60)).isEqualTo(baselineMinutes);
        return CronSchedule.of(WindowSchedule.expressions(baseline, baselineMinutes, windows));
    }

    private static Instant berlin(String local) {
        return LocalDateTime.parse(local).atZone(BERLIN).toInstant();
    }

    private static Duration gap(CronSchedule schedule, String local) {
        Instant at = berlin(local);
        return Duration.between(at, schedule.next(at, BERLIN));
    }

    @Test
    void morningCommuteIsDenseInsideAndSparseOutside() {
        // Mon-Fri 06:30-08:00 with 10 min lead time, every 3 minutes; baseline every 5 minutes
        CronSchedule schedule = compile(5, List.of(new RefreshWindow(WORKDAYS, 6 * 60 + 20, 8 * 60, 3)));

        assertThat(schedule.header()).startsWith("*/5 * * * *;");
        // 2026-12-07 is a Monday
        assertThat(schedule.next(berlin("2026-12-07T06:19:30"), BERLIN)).isEqualTo(berlin("2026-12-07T06:20:00"));
        assertThat(gap(schedule, "2026-12-07T06:20:00")).isEqualTo(Duration.ofMinutes(1)); // 06:21 is a multiple of 3
        assertThat(gap(schedule, "2026-12-07T06:21:00")).isEqualTo(Duration.ofMinutes(3));
        assertThat(gap(schedule, "2026-12-07T07:58:00")).isEqualTo(Duration.ofMinutes(2)); // 08:00 baseline
        assertThat(gap(schedule, "2026-12-07T08:00:00")).isEqualTo(Duration.ofMinutes(5));
        assertThat(gap(schedule, "2026-12-07T09:00:00")).isEqualTo(Duration.ofMinutes(5));
        // Saturday: only the baseline
        assertThat(gap(schedule, "2026-12-12T06:30:00")).isEqualTo(Duration.ofMinutes(5));
        for (int minute = 0; minute < 100; minute++) {
            ZonedDateTime at = ZonedDateTime.of(2026, 12, 8, 6, 20, 0, 0, BERLIN).plusMinutes(minute);
            assertThat(Duration.between(at.toInstant(), schedule.next(at.toInstant(), BERLIN)))
                    .as("gap at " + at).isLessThanOrEqualTo(Duration.ofMinutes(3));
        }
    }

    @Test
    void theDeviceWakesUpOnceAtTheEndOfAWindowSoNoOutdatedBoardStays() {
        // Mon 06:30-07:10 with 10 min lead time, every 3 minutes; baseline every 60 minutes
        CronSchedule schedule = compile(60, List.of(new RefreshWindow(Set.of(DayOfWeek.MONDAY), 6 * 60 + 20,
                7 * 60 + 10, 3)));

        // 2026-12-07 is a Monday: last refresh inside the window at 07:09, then 07:10 (window over), then baseline
        assertThat(schedule.next(berlin("2026-12-07T07:09:00"), BERLIN)).isEqualTo(berlin("2026-12-07T07:10:00"));
        assertThat(schedule.next(berlin("2026-12-07T07:10:00"), BERLIN)).isEqualTo(berlin("2026-12-07T08:00:00"));
        // the end minute is not dense: the interval lookup still says the window is over
        assertThat(WindowSchedule.intervalAt(List.of(new RefreshWindow(Set.of(DayOfWeek.MONDAY), 6 * 60 + 20,
                7 * 60 + 10, 3)), LocalDateTime.parse("2026-12-07T07:10"), 60)).isZero();
        // other days: only the baseline
        assertThat(schedule.next(berlin("2026-12-08T07:09:00"), BERLIN)).isEqualTo(berlin("2026-12-08T08:00:00"));
    }

    @Test
    void anOvernightWindowWakesUpAtItsEndOnTheNextDay() {
        // Friday 23:00 - Saturday 01:10 every 5 minutes, baseline every 60
        CronSchedule schedule = compile(60, List.of(new RefreshWindow(Set.of(DayOfWeek.FRIDAY), 23 * 60, 70, 5)));
        assertThat(schedule.next(berlin("2026-12-12T01:05:00"), BERLIN)).isEqualTo(berlin("2026-12-12T01:10:00"));
        assertThat(schedule.next(berlin("2026-12-12T01:10:00"), BERLIN)).isEqualTo(berlin("2026-12-12T02:00:00"));
    }

    @Test
    void theDenseIntervalHeaderAndTheIntervalLookupAgree() {
        List<RefreshWindow> windows = List.of(new RefreshWindow(WORKDAYS, 6 * 60 + 30, 8 * 60, 3),
                new RefreshWindow(WORKDAYS, 12 * 60 + 30, 13 * 60 + 30, 2));
        assertThat(WindowSchedule.intervalAt(windows, LocalDateTime.parse("2026-12-07T06:45"), 5)).isEqualTo(3);
        assertThat(WindowSchedule.intervalAt(windows, LocalDateTime.parse("2026-12-07T13:00"), 5)).isEqualTo(2);
        assertThat(WindowSchedule.intervalAt(windows, LocalDateTime.parse("2026-12-07T08:00"), 5)).isZero();
        assertThat(WindowSchedule.intervalAt(windows, LocalDateTime.parse("2026-12-12T06:45"), 5)).isZero();
    }

    @Test
    void windowsThatAreNotDenserThanTheBaselineAddNothing() {
        CronSchedule schedule = compile(5, List.of(new RefreshWindow(WORKDAYS, 6 * 60, 8 * 60, 5),
                new RefreshWindow(WORKDAYS, 9 * 60, 10 * 60, 7)));
        assertThat(schedule.header()).isEqualTo("*/5 * * * *");
    }

    @Test
    void overnightWindowsBelongToTheirStartDay() {
        // Friday 23:00 - Saturday 01:00 every 5 minutes, baseline every 30
        CronSchedule schedule = compile(30, List.of(new RefreshWindow(Set.of(DayOfWeek.FRIDAY), 23 * 60, 60, 5)));
        assertThat(gap(schedule, "2026-12-11T23:00:00")).isEqualTo(Duration.ofMinutes(5));
        assertThat(gap(schedule, "2026-12-12T00:40:00")).isEqualTo(Duration.ofMinutes(5));
        assertThat(gap(schedule, "2026-12-12T01:00:00")).isEqualTo(Duration.ofMinutes(30));
        // Thursday night is not part of it
        assertThat(gap(schedule, "2026-12-10T23:00:00")).isEqualTo(Duration.ofMinutes(30));
        assertThat(gap(schedule, "2026-12-11T00:30:00")).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    void endAt2400AndShortRunsWithoutAnAlignedMinute() {
        CronSchedule schedule = compile(60, List.of(new RefreshWindow(Set.of(DayOfWeek.SUNDAY), 22 * 60 + 1, 1440, 10),
                new RefreshWindow(Set.of(DayOfWeek.MONDAY), 7 * 60 + 1, 7 * 60 + 4, 5)));
        // 2026-12-13 is a Sunday
        assertThat(schedule.next(berlin("2026-12-13T22:00:30"), BERLIN)).isEqualTo(berlin("2026-12-13T22:01:00"));
        assertThat(gap(schedule, "2026-12-13T23:50:00")).isEqualTo(Duration.ofMinutes(10));
        // the window start itself is a refresh even if no multiple of 5 lies in 07:01-07:03
        assertThat(schedule.next(berlin("2026-12-14T07:00:00"), BERLIN)).isEqualTo(berlin("2026-12-14T07:01:00"));
    }

    @Test
    void manyWindowsAreCoarsenedToASupersetWithinTheDeviceLimits() {
        Random random = new Random(42);
        for (int round = 0; round < 40; round++) {
            List<RefreshWindow> windows = new ArrayList<>();
            int count = 1 + random.nextInt(25);
            for (int i = 0; i < count; i++) {
                Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
                days.add(DayOfWeek.of(1 + random.nextInt(7)));
                if (random.nextBoolean()) {
                    days.add(DayOfWeek.of(1 + random.nextInt(7)));
                }
                int start = random.nextInt(1440);
                int end = (start + 7 + random.nextInt(200)) % 1440;
                if (end == start || end == 0) {
                    end = start + 1 > 1439 ? 1 : start + 1;
                }
                windows.add(new RefreshWindow(days, start, end, 1 + random.nextInt(5)));
            }
            List<String> expressions = WindowSchedule.expressions("*/30 * * * *", 30, windows);
            CronSchedule schedule = CronSchedule.of(expressions);
            assertThat(expressions).hasSizeLessThanOrEqualTo(CronSchedule.MAX_EXPRESSIONS);
            assertThat(schedule.header().length()).isLessThanOrEqualTo(CronSchedule.MAX_HEADER);
            // superset: from any minute inside a window the next refresh comes within the window's interval
            for (int probe = 0; probe < 60; probe++) {
                RefreshWindow window = windows.get(random.nextInt(windows.size()));
                DayOfWeek day = window.days().iterator().next();
                int length = window.overnight() ? 1440 - window.startMinute() + window.endMinute()
                        : window.endMinute() - window.startMinute();
                int offset = random.nextInt(length);
                // a week in January (no DST change): 2027-01-04 is a Monday
                ZonedDateTime at = ZonedDateTime.of(2027, 1, 3 + day.getValue(), 0, 0, 0, 0, BERLIN)
                        .plusMinutes(window.startMinute() + offset);
                if (offset + WindowSchedule.step(window.intervalMinutes()) >= length) {
                    continue; // the last partial interval of a window has no own refresh
                }
                Duration gap = Duration.between(at.toInstant(), schedule.next(at.toInstant(), BERLIN));
                assertThat(gap).as("round " + round + " at " + at + " in " + window + "\n" + schedule.header())
                        .isLessThanOrEqualTo(Duration.ofMinutes(WindowSchedule.step(window.intervalMinutes())));
            }
        }
    }
}
