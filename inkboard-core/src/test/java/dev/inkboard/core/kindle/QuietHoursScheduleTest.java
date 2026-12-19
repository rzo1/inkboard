package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.target.QuietHours;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.spi.schedule.RefreshWindow;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * M9 battery review: quiet hours in the device schedule. The schedules are evaluated with the device's own cron logic
 * ({@link CronSchedule#next}, a port of next-wakeup + cron-parser 0.7.7 incl. its weekday overshoot) and compared with
 * the wake-ups the rules ask for, minute by minute.
 */
class QuietHoursScheduleTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final QuietHours NIGHT = new QuietHours(23 * 60, 5 * 60);
    private static final Set<DayOfWeek> WORKDAYS = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);

    @Test
    void theDefaultBaselineIsEveryThirtyMinutesFromFiveToHalfPastTen() {
        assertThat(WindowSchedule.baseline(1800, NIGHT)).containsExactly("*/30 5-22 * * *");
        assertThat(WindowSchedule.baseline(1800, null)).containsExactly("*/30 * * * *");
        assertThat(WindowSchedule.baseline(3600, NIGHT)).containsExactly("0 5-22 * * *");
    }

    @Test
    void partialHoursAndTheQuietEndGetTheirOwnMinutes() {
        // 22:45-06:10: 06:00 is quiet, 06:10 is the end (first image of the morning), 22:30 is the last one
        assertThat(WindowSchedule.baseline(1800, new QuietHours(22 * 60 + 45, 6 * 60 + 10)))
                .containsExactly("*/30 7-22 * * *", "10,30 6 * * *");
        // two-hour hint: the even hours outside, plus 05:00
        assertThat(WindowSchedule.baseline(7200, NIGHT)).containsExactly("0 5,6,8,10,12,14,16,18,20,22 * * *");
        // a daily hint whose only wake-up (00:00) is quiet: the end minute remains
        assertThat(WindowSchedule.baseline(86_400, NIGHT)).containsExactly("0 5 * * *");
        // quiet hours within one day (an afternoon nap of the display)
        assertThat(WindowSchedule.baseline(1800, new QuietHours(13 * 60, 15 * 60)))
                .containsExactly("*/30 0-12,15-23 * * *");
        for (String expression : WindowSchedule.baseline(1800, new QuietHours(22 * 60 + 45, 6 * 60 + 10))) {
            assertThat(expression).as("weekday-independent").endsWith(" * * *");
        }
    }

    @Test
    void theDeviceSleepsThroughTheNightAndWakesAtTheEnd() {
        CronSchedule schedule = CronSchedule.of(WindowSchedule.baseline(1800, NIGHT));
        // 2026-12-07 is a Monday
        assertThat(schedule.next(berlin("2026-12-07T22:30:00"), BERLIN)).isEqualTo(berlin("2026-12-08T05:00:00"));
        assertThat(schedule.next(berlin("2026-12-08T05:00:00"), BERLIN)).isEqualTo(berlin("2026-12-08T05:30:00"));
        assertThat(RefreshHintSchedule.wakesPerDay(schedule, BERLIN, berlin("2026-12-07T00:00:00"))).isEqualTo(36.0);
    }

    @Test
    void aWindowInsideTheQuietHoursStillWakesTheDevice() {
        // early shift: Mon-Fri 04:30-05:30 every 5 minutes; baseline 30 min; night 23-05
        List<RefreshWindow> windows = List.of(new RefreshWindow(WORKDAYS, 4 * 60 + 30, 5 * 60 + 30, 5));
        CronSchedule schedule = CronSchedule.of(WindowSchedule.expressions(WindowSchedule.baseline(1800, NIGHT), 30,
                NIGHT, windows));
        assertThat(schedule.next(berlin("2026-12-07T22:30:00"), BERLIN)).isEqualTo(berlin("2026-12-08T04:30:00"));
        assertThat(schedule.next(berlin("2026-12-08T04:30:00"), BERLIN)).isEqualTo(berlin("2026-12-08T04:35:00"));
        // Saturday: no window, the night is quiet
        assertThat(schedule.next(berlin("2026-12-11T22:30:00"), BERLIN)).isEqualTo(berlin("2026-12-12T05:00:00"));
    }

    @Test
    void aWindowNoDenserThanTheBaselineCountsOnlyInsideTheQuietHours() {
        // Mon 22:00-23:30 every 30 minutes, baseline 30: before 23:00 the baseline does it; 23:00 comes from the
        // window, 23:30 is its end wake-up
        List<RefreshWindow> windows = List.of(new RefreshWindow(Set.of(DayOfWeek.MONDAY), 22 * 60, 23 * 60 + 30, 30));
        CronSchedule schedule = CronSchedule.of(WindowSchedule.expressions(WindowSchedule.baseline(1800, NIGHT), 30,
                NIGHT, windows));
        assertThat(schedule.next(berlin("2026-12-07T22:30:00"), BERLIN)).isEqualTo(berlin("2026-12-07T23:00:00"));
        assertThat(schedule.next(berlin("2026-12-07T23:00:00"), BERLIN)).isEqualTo(berlin("2026-12-07T23:30:00"));
        assertThat(schedule.next(berlin("2026-12-07T23:30:00"), BERLIN)).isEqualTo(berlin("2026-12-08T05:00:00"));
        assertThat(WindowSchedule.intervalAt(windows, LocalDateTime.parse("2026-12-07T23:10"), 30, NIGHT))
                .isEqualTo(30);
        assertThat(WindowSchedule.intervalAt(windows, LocalDateTime.parse("2026-12-07T22:10"), 30, NIGHT)).isZero();
        // without quiet hours the window adds nothing (M5 rule)
        assertThat(WindowSchedule.expressions(List.of("*/30 * * * *"), 30, null, windows))
                .containsExactly("*/30 * * * *");
    }

    @Test
    void theRefreshHeaderInsideTheQuietHoursIsTheTimeUntilTheirEnd() {
        RefreshHintSchedule generator = new RefreshHintSchedule();
        TargetEntity target = new TargetEntity("t", 0);
        target.setTimezone("Europe/Berlin");
        target.setRefreshSeconds(1800);
        target.setQuietHours(NIGHT);
        assertThat(generator.refreshSeconds(target, berlin("2026-12-07T12:00:00"))).isEqualTo(1800);
        assertThat(generator.refreshSeconds(target, berlin("2026-12-07T23:00:00"))).isEqualTo(6 * 3600);
        assertThat(generator.refreshSeconds(target, berlin("2026-12-08T04:59:30"))).isEqualTo(1800);
        assertThat(RefreshHintSchedule.fallbackExpression(target)).isEqualTo("*/30 5-22 * * *");
        target.setQuietHours(null);
        assertThat(generator.refreshSeconds(target, berlin("2026-12-07T23:00:00"))).isEqualTo(1800);
        assertThat(RefreshHintSchedule.fallbackExpression(target)).isEqualTo("*/30 * * * *");
    }

    /**
     * Fixed-seed random configurations (hint, quiet hours, two windows on random days): the device, waking at
     * {@code next()} of its last wake-up for two weeks, wakes exactly at the minutes the rules ask for: the baseline
     * outside the quiet hours, their end, every dense minute of a window and its end. This includes the weekday
     * overshoot of cron-parser 0.7.7, which the daily quiet-end wake-up re-anchors.
     */
    @Test
    void theDeviceWakesExactlyAsTheRulesSayForRandomConfigurations() {
        Random random = new Random(20261207);
        int[] periods = {5, 10, 15, 20, 30, 60, 120};
        int[] steps = {1, 2, 3, 4, 5, 10, 15};
        int checked = 0;
        for (int round = 0; round < 60; round++) {
            int period = periods[random.nextInt(periods.length)];
            QuietHours quiet = random.nextInt(5) == 0 ? null : quiet(random);
            List<RefreshWindow> windows = new ArrayList<>();
            // two windows in different halves of the day, so they never overlap (the reference below needs that)
            for (int half = 0; half < 2; half++) {
                Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
                for (DayOfWeek day : DayOfWeek.values()) {
                    if (random.nextBoolean()) {
                        days.add(day);
                    }
                }
                if (days.isEmpty()) {
                    days.add(DayOfWeek.of(1 + random.nextInt(7)));
                }
                int start = half * 720 + random.nextInt(500);
                int end = start + 15 + random.nextInt(200);
                windows.add(new RefreshWindow(days, start, end, steps[random.nextInt(steps.length)]));
            }
            List<String> expressions = WindowSchedule.expressions(WindowSchedule.baseline(period * 60, quiet), period,
                    quiet, windows);
            CronSchedule schedule = CronSchedule.of(expressions);
            // 2026-12-07 00:00 UTC is a Monday; UTC has no DST, so wall minutes and instants agree
            LocalDateTime from = LocalDateTime.parse("2026-12-07T00:00");
            TreeSet<LocalDateTime> actual = new TreeSet<>();
            Instant at = from.toInstant(ZoneOffset.UTC).minusSeconds(1);
            Instant end = from.plusDays(14).toInstant(ZoneOffset.UTC);
            while (true) {
                Instant next = schedule.next(at, ZoneOffset.UTC);
                if (next == null || !next.isBefore(end)) {
                    break;
                }
                actual.add(LocalDateTime.ofInstant(next, ZoneOffset.UTC));
                at = next;
            }
            TreeSet<LocalDateTime> expected = expected(from, period, quiet, windows);
            String what = "period %d, quiet %s, windows %s, schedule %s".formatted(period, quiet, windows,
                    schedule.header());
            if (WindowSchedule.exact(WindowSchedule.baseline(period * 60, quiet), period, quiet, windows)) {
                assertThat(actual).as(what).isEqualTo(expected);
                checked++;
            } else {
                // coarsened to fit the device's limits: never fewer wake-ups
                assertThat(actual).as(what).containsAll(expected);
            }
        }
        assertThat(checked).as("configurations checked exactly").isGreaterThan(30);
    }

    private static QuietHours quiet(Random random) {
        int start = 18 * 60 + random.nextInt(8 * 60); // 18:00-01:59
        int length = 60 + random.nextInt(10 * 60);
        return new QuietHours(start % 1440, (start + length) % 1440);
    }

    /** The rules, minute by minute (independent of WindowSchedule's profile code). Windows must not overlap. */
    private static TreeSet<LocalDateTime> expected(LocalDateTime from, int period, QuietHours quiet,
            List<RefreshWindow> windows) {
        TreeSet<LocalDateTime> wakes = new TreeSet<>();
        for (int i = 0; i < 14 * 1440; i++) {
            LocalDateTime t = from.plusMinutes(i);
            int m = t.getHour() * 60 + t.getMinute();
            boolean wake = m % period == 0 && (quiet == null || !quiet.contains(m));
            wake |= quiet != null && m == quiet.endMinute();
            for (RefreshWindow window : windows) {
                int step = WindowSchedule.step(window.intervalMinutes());
                boolean active = window.days().contains(t.getDayOfWeek()) && m >= window.startMinute()
                        && m < window.endMinute();
                boolean counts = step < period || quiet != null && quiet.contains(m);
                if (active && counts) {
                    // a run starts at the window start, or (window not denser than the baseline) at the first
                    // quiet minute of the window
                    boolean runStart = m == window.startMinute() || step >= period && !quiet.contains(m - 1);
                    wake |= runStart || m % step == 0;
                }
                boolean anyCounts = step < period || quiet != null && overlaps(window, quiet);
                wake |= anyCounts && window.days().contains(t.getDayOfWeek()) && m == window.endMinute();
            }
            if (wake) {
                wakes.add(t);
            }
        }
        return wakes;
    }

    private static boolean overlaps(RefreshWindow window, QuietHours quiet) {
        for (int m = window.startMinute(); m < window.endMinute(); m++) {
            if (quiet.contains(m)) {
                return true;
            }
        }
        return false;
    }

    private static Instant berlin(String local) {
        return LocalDateTime.parse(local).atZone(BERLIN).toInstant();
    }
}
