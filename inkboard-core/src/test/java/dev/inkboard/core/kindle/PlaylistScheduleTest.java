package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.target.QuietHours;
import dev.inkboard.spi.schedule.RefreshWindow;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Per-window refresh intervals of playlist pages in the device schedule (2026-12-19). The schedules are evaluated
 * with the device's own cron logic ({@link CronSchedule#next}) in a loop that behaves like the device: after every
 * wake-up it fetches and follows the schedule the server computes at that instant.
 */
class PlaylistScheduleTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final QuietHours EVENING = new QuietHours(21 * 60, 5 * 60);
    private static final LocalDate VISIT = LocalDate.of(2026, 12, 26);
    private static final Set<DayOfWeek> ALL = EnumSet.allOf(DayOfWeek.class);

    /** Start (Saturday all day, no own interval), news (always), visit (26.12. only, exclusive, every 5 min). */
    private static final List<Playlist.Entry> CHRISTMAS = List.of(
            new Playlist.Entry("start", true, List.of(new PageWindow(0, 1440, EnumSet.of(DayOfWeek.SATURDAY)))),
            new Playlist.Entry("news", true, List.of()),
            new Playlist.Entry("visit", true, List.of(new PageWindow(0, 1440, ALL, 5)), VISIT, VISIT, true));

    private static List<String> expressions(List<Playlist.Entry> entries, int refreshSeconds, QuietHours quiet,
            LocalDate today) {
        return WindowSchedule.expressions(WindowSchedule.baseline(refreshSeconds, quiet),
                RefreshHintSchedule.periodMinutes(refreshSeconds), quiet,
                PlaylistRefreshWindows.windows(entries, today), today);
    }

    /** The device's wake-ups in (from, to], fetching (and so getting a new schedule) at every one. */
    private static List<LocalDateTime> simulate(List<Playlist.Entry> entries, int refreshSeconds, QuietHours quiet,
            ZoneId zone, LocalDateTime from, LocalDateTime to) {
        List<LocalDateTime> wakes = new ArrayList<>();
        Instant at = from.atZone(zone).toInstant();
        Instant end = to.atZone(zone).toInstant();
        while (true) {
            CronSchedule schedule = CronSchedule.of(expressions(entries, refreshSeconds, quiet,
                    LocalDate.ofInstant(at, zone)));
            Instant next = schedule.next(at, zone);
            if (next == null || next.isAfter(end)) {
                return wakes;
            }
            wakes.add(LocalDateTime.ofInstant(next, zone));
            at = next;
        }
    }

    private static void every(List<LocalDateTime> into, LocalDateTime from, LocalDateTime until, int minutes) {
        for (LocalDateTime t = from; !t.isAfter(until); t = t.plusMinutes(minutes)) {
            into.add(t);
        }
    }

    @Test
    void fiveMinutesOnlyOnTheVisitDayThroughTheQuietHours() {
        List<LocalDateTime> wakes = simulate(CHRISTMAS, 1800, EVENING, BERLIN, LocalDateTime.of(2026, 12, 25, 12, 0),
                LocalDateTime.of(2026, 12, 27, 12, 0));

        List<LocalDateTime> expected = new ArrayList<>();
        every(expected, LocalDateTime.of(2026, 12, 25, 12, 30), LocalDateTime.of(2026, 12, 25, 20, 30), 30);
        every(expected, VISIT.atStartOfDay(), VISIT.atTime(23, 55), 5); // quiet hours of 26.12. included
        expected.add(LocalDateTime.of(2026, 12, 27, 0, 0)); // the end of the day: the first image after it
        every(expected, LocalDateTime.of(2026, 12, 27, 5, 0), LocalDateTime.of(2026, 12, 27, 12, 0), 30);
        assertThat(wakes).containsExactlyElementsOf(expected);
    }

    @Test
    void theDatedExpressionAppearsOnlyWhileTheDateIsCurrentOrComingUp() {
        // 19.12.: 26.12. is the eighth day of the horizon
        assertThat(expressions(CHRISTMAS, 1800, EVENING, LocalDate.of(2026, 12, 19)))
                .containsExactly("*/30 5-20 * * *", "*/5 0-23 26 12 *");
        assertThat(expressions(CHRISTMAS, 1800, EVENING, LocalDate.of(2026, 12, 18)))
                .containsExactly("*/30 5-20 * * *");
        assertThat(expressions(CHRISTMAS, 1800, EVENING, VISIT))
                .containsExactly("*/30 5-20 * * *", "*/5 0-23 26 12 *", "0 0 27 12 *");
        assertThat(expressions(CHRISTMAS, 1800, EVENING, VISIT.plusDays(1))).containsExactly("*/30 5-20 * * *");
        // a year later the page is expired and the date is not written again
        assertThat(expressions(CHRISTMAS, 1800, EVENING, LocalDate.of(2027, 12, 24))).containsExactly("*/30 5-20 * * *");
        for (LocalDate day = LocalDate.of(2026, 12, 10); day.isBefore(LocalDate.of(2027, 1, 10)); day = day.plusDays(1)) {
            assertThat(CronSchedule.deviceAccepts(String.join(";", expressions(CHRISTMAS, 1800, EVENING, day))))
                    .isTrue();
        }
    }

    @Test
    void theRefreshHeaderUsesTheIntervalOnlyOnThatDate() {
        List<RefreshWindow> windows = PlaylistRefreshWindows.windows(CHRISTMAS, LocalDate.of(2026, 12, 20));
        assertThat(WindowSchedule.intervalAt(windows, VISIT.atTime(3, 0), 30, EVENING)).isEqualTo(5);
        assertThat(WindowSchedule.intervalAt(windows, VISIT.atTime(23, 59), 30, EVENING)).isEqualTo(5);
        assertThat(WindowSchedule.intervalAt(windows, VISIT.minusDays(7).atTime(12, 0), 30, EVENING)).isZero();
        assertThat(WindowSchedule.intervalAt(windows, VISIT.plusDays(1).atTime(0, 0), 30, EVENING)).isZero();
    }

    @Test
    void quietHoursAreOverriddenOnlyInsideTheWindow() {
        List<Playlist.Entry> entries = List.of(new Playlist.Entry("news", true, List.of()),
                new Playlist.Entry("late", true, List.of(new PageWindow(22 * 60, 23 * 60, ALL, 5)), VISIT, VISIT,
                        false));
        List<LocalDateTime> wakes = simulate(entries, 1800, EVENING, BERLIN, VISIT.atTime(12, 0),
                VISIT.plusDays(1).atTime(6, 0));

        List<LocalDateTime> expected = new ArrayList<>();
        every(expected, VISIT.atTime(12, 30), VISIT.atTime(20, 30), 30);
        every(expected, VISIT.atTime(22, 0), VISIT.atTime(23, 0), 5); // 23:00: end of the window
        every(expected, VISIT.plusDays(1).atTime(5, 0), VISIT.plusDays(1).atTime(6, 0), 30);
        assertThat(wakes).containsExactlyElementsOf(expected);
    }

    @Test
    void aRangeOverNewYearUsesOneExpressionPerMonth() {
        List<Playlist.Entry> entries = List.of(new Playlist.Entry("news", true, List.of()),
                new Playlist.Entry("party", true, List.of(new PageWindow(0, 1440, ALL, 10)),
                        LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1), true));
        assertThat(expressions(entries, 1800, EVENING, LocalDate.of(2026, 12, 28)))
                .containsExactly("*/30 5-20 * * *", "*/10 0-23 31 12 *", "*/10 0-23 1 1 *", "0 0 2 1 *");
        assertThat(expressions(entries, 1800, EVENING, LocalDate.of(2027, 1, 1)))
                .containsExactly("*/30 5-20 * * *", "*/10 0-23 1 1 *", "0 0 2 1 *");

        List<LocalDateTime> wakes = simulate(entries, 1800, EVENING, BERLIN, LocalDateTime.of(2026, 12, 30, 12, 0),
                LocalDateTime.of(2027, 1, 2, 12, 0));
        List<LocalDateTime> expected = new ArrayList<>();
        every(expected, LocalDateTime.of(2026, 12, 30, 12, 30), LocalDateTime.of(2026, 12, 30, 20, 30), 30);
        every(expected, LocalDateTime.of(2026, 12, 31, 0, 0), LocalDateTime.of(2027, 1, 1, 23, 50), 10);
        expected.add(LocalDateTime.of(2027, 1, 2, 0, 0));
        every(expected, LocalDateTime.of(2027, 1, 2, 5, 0), LocalDateTime.of(2027, 1, 2, 12, 0), 30);
        assertThat(wakes).containsExactlyElementsOf(expected);
    }

    @Test
    void aLongRangeCoveringTheHorizonIsWrittenAsAWeeklyWindow() {
        List<Playlist.Entry> entries = List.of(new Playlist.Entry("advent", true,
                List.of(new PageWindow(7 * 60, 8 * 60, EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), 5)),
                LocalDate.of(2026, 11, 29), LocalDate.of(2027, 1, 6), false));
        assertThat(expressions(entries, 1800, EVENING, LocalDate.of(2026, 12, 7)))
                .containsExactly("*/30 5-20 * * *", "*/5 7 * * 1-5", "0 8 * * 1-5");
        // near the end of the range: the concrete dates
        assertThat(expressions(entries, 1800, EVENING, LocalDate.of(2027, 1, 2)))
                .containsExactly("*/30 5-20 * * *", "*/5 7 4-6 1 *", "0 8 4-6 1 *");
    }

    @Test
    void aNormalPageGivesWayToAnEligibleExclusivePageMinuteByMinute() {
        List<Playlist.Entry> entries = List.of(
                new Playlist.Entry("start", true, List.of(new PageWindow(8 * 60, 12 * 60,
                        EnumSet.of(DayOfWeek.SATURDAY), 2))),
                new Playlist.Entry("visit", true, List.of(new PageWindow(10 * 60, 16 * 60, ALL)), VISIT, VISIT, true));

        List<RefreshWindow> windows = PlaylistRefreshWindows.windows(entries, LocalDate.of(2026, 12, 20));
        Set<DayOfWeek> saturday = EnumSet.of(DayOfWeek.SATURDAY);
        assertThat(windows).containsExactlyInAnyOrder(
                new RefreshWindow(saturday, 480, 720, 2, null, VISIT.minusDays(1)),
                new RefreshWindow(saturday, 480, 600, 2, VISIT, VISIT),
                new RefreshWindow(saturday, 480, 720, 2, VISIT.plusDays(1), null));

        List<LocalDateTime> visitDay = simulate(entries, 1800, null, BERLIN, VISIT.atTime(7, 0), VISIT.atTime(13, 0));
        List<LocalDateTime> expected = new ArrayList<>();
        expected.add(VISIT.atTime(7, 30));
        every(expected, VISIT.atTime(8, 0), VISIT.atTime(9, 58), 2);
        every(expected, VISIT.atTime(10, 0), VISIT.atTime(13, 0), 30);
        assertThat(visitDay).containsExactlyElementsOf(expected);

        LocalDate saturdayBefore = VISIT.minusDays(7);
        List<LocalDateTime> normal = simulate(entries, 1800, null, BERLIN, saturdayBefore.atTime(7, 0),
                saturdayBefore.atTime(13, 0));
        expected.clear();
        expected.add(saturdayBefore.atTime(7, 30));
        every(expected, saturdayBefore.atTime(8, 0), saturdayBefore.atTime(11, 58), 2);
        every(expected, saturdayBefore.atTime(12, 0), saturdayBefore.atTime(13, 0), 30);
        assertThat(normal).containsExactlyElementsOf(expected);
    }

    @Test
    void disabledAndExpiredPagesContributeNothing() {
        List<Playlist.Entry> entries = List.of(
                new Playlist.Entry("off", false, List.of(new PageWindow(0, 1440, ALL, 5))),
                new Playlist.Entry("past", true, List.of(new PageWindow(0, 1440, ALL, 5)), VISIT, VISIT, false),
                new Playlist.Entry("plain", true, List.of(new PageWindow(0, 1440, ALL))));
        assertThat(PlaylistRefreshWindows.windows(entries, VISIT.plusDays(1))).isEmpty();
    }

    /**
     * Random playlists around a fixed date: (1) the page windows the schedule gets ask for exactly the interval the
     * eligible pages want, minute by minute; (2) the compiled schedule, coarsened or not, wakes the device at least
     * as often as asked inside the windows ({@link #assertDense}).
     */
    @Test
    void randomPlaylistsGetExactlyTheirIntervalsAndNeverFewerWakeUps() {
        Random random = new Random(20261219);
        for (int round = 0; round < 60; round++) {
            LocalDate today = VISIT.minusDays(random.nextInt(10));
            List<Playlist.Entry> entries = new ArrayList<>();
            int pages = 1 + random.nextInt(5);
            for (int p = 0; p < pages; p++) {
                List<PageWindow> windows = new ArrayList<>();
                int count = random.nextInt(3);
                for (int w = 0; w < count; w++) {
                    int start = random.nextInt(96) * 15;
                    int end = random.nextInt(96) * 15 + 15;
                    if (end == start) {
                        end = start + 15;
                    }
                    EnumSet<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
                    days.add(DayOfWeek.of(1 + random.nextInt(7)));
                    if (random.nextBoolean()) {
                        days.add(DayOfWeek.of(1 + random.nextInt(7)));
                    }
                    Integer refresh = random.nextInt(3) == 0 ? null : 1 + random.nextInt(30);
                    windows.add(new PageWindow(start, end, days, refresh));
                }
                LocalDate from = random.nextBoolean() ? null : VISIT.plusDays(random.nextInt(9) - 4);
                LocalDate until = random.nextBoolean() ? null
                        : (from == null ? VISIT : from).plusDays(random.nextInt(4));
                entries.add(new Playlist.Entry("p" + p, random.nextInt(6) != 0, windows, from, until,
                        random.nextInt(3) == 0));
            }
            List<RefreshWindow> windows = PlaylistRefreshWindows.windows(entries, today);
            CronSchedule schedule = CronSchedule.of(WindowSchedule.expressions(List.of("0 0 * * *"), 1440, null,
                    windows, today));
            int[] dense = new int[WindowSchedule.HORIZON_DAYS * 1440];
            for (int i = 0; i < dense.length; i++) {
                LocalDateTime t = today.atStartOfDay().plusMinutes(i);
                int wanted = 0;
                for (Playlist.Entry entry : Playlist.rotating(entries, t)) {
                    for (PageWindow window : entry.windows()) {
                        if (window.refreshMinutes() != null && window.activeAt(t)) {
                            int step = WindowSchedule.step(window.refreshMinutes());
                            wanted = wanted == 0 ? step : Math.min(wanted, step);
                        }
                    }
                }
                assertThat(WindowSchedule.intervalAt(windows, t, 1440, null)).as("round %d at %s: %s", round, t,
                        entries).isEqualTo(wanted);
                dense[i] = wanted;
            }
            assertDense(schedule, today, dense, "round " + round);
        }
    }

    @Test
    void manyDatedWindowsAreCoarsenedToASupersetThatTheDeviceAccepts() {
        List<Playlist.Entry> entries = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            List<PageWindow> windows = new ArrayList<>();
            for (int w = 0; w < 4; w++) {
                windows.add(new PageWindow(i * 97 + w * 233 % 1300, i * 97 + w * 233 % 1300 + 37, ALL, 3 + i + w));
            }
            entries.add(new Playlist.Entry("p" + i, true, windows, VISIT.minusDays(i % 3), VISIT.plusDays(i % 2),
                    false));
        }
        LocalDate today = VISIT.minusDays(3);
        List<RefreshWindow> windows = PlaylistRefreshWindows.windows(entries, today);
        List<String> expressions = WindowSchedule.expressions(List.of("*/30 * * * *"), 30, null, windows, today);
        assertThat(expressions.size()).isLessThanOrEqualTo(CronSchedule.MAX_EXPRESSIONS);
        CronSchedule schedule = CronSchedule.of(expressions);
        int[] dense = new int[WindowSchedule.HORIZON_DAYS * 1440];
        for (int i = 0; i < dense.length; i++) {
            dense[i] = WindowSchedule.intervalAt(windows, today.atStartOfDay().plusMinutes(i), 30, null);
        }
        assertThat(java.util.Arrays.stream(dense).filter(step -> step != 0).count()).isGreaterThan(1000);
        assertDense(schedule, today, dense, "coarsened");
    }

    /**
     * Inside the windows the device wakes up at least as often as asked: from every dense minute whose next
     * {@code step} minutes all lie inside windows, the next wake-up comes within {@code step} minutes. (The coarsened
     * forms keep this, not the exact minute grid: a union of every 15 and every 20 minutes fires every 15.)
     *
     * @param dense per minute of the horizon from {@code today} 00:00 UTC: the step asked for, 0 = none
     */
    private static void assertDense(CronSchedule schedule, LocalDate today, int[] dense, String what) {
        for (int i = 0; i < dense.length; i++) {
            int step = dense[i];
            if (step == 0 || i + step > dense.length) {
                continue;
            }
            boolean inside = true;
            for (int j = i; j < i + step && inside; j++) {
                inside = dense[j] != 0;
            }
            if (!inside) {
                continue; // the window ends first: its end wake-up is the exact form's business
            }
            LocalDateTime t = today.atStartOfDay().plusMinutes(i);
            Instant instant = t.atZone(ZoneOffset.UTC).toInstant();
            Instant next = schedule.next(instant.minus(Duration.ofMinutes(1)), ZoneOffset.UTC);
            assertThat(next).as("%s: wake-up after %s", what, t).isNotNull();
            assertThat(Duration.between(instant, next).toMinutes()).as("%s: wake-up within %d min of %s in %s", what,
                    step, t, schedule.header()).isLessThan(step);
        }
    }
}
