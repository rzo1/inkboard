package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.schedule.RefreshWindow;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Module refresh windows (e.g. transit) follow the date range and exclusivity of the page their widgets sit on
 * (adversary r1, MINOR), and the number of schedule windows stays bounded for large playlists.
 */
class PlaylistModuleWindowsTest {

    private static final Set<DayOfWeek> ALL = EnumSet.allOf(DayOfWeek.class);
    private static final Set<DayOfWeek> WEEKDAYS = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19); // Saturday
    /** A transit-like window: Mon-Fri 06:20-08:00 every 3 minutes. */
    private static final RefreshWindow COMMUTE = new RefreshWindow(WEEKDAYS, 380, 480, 3);

    private static int intervalAt(List<RefreshWindow> windows, LocalDateTime local) {
        return WindowSchedule.intervalAt(windows, local, 30);
    }

    @Test
    void aPageValidFromNextMonthAddsNoModuleWakeUpsBeforeItsRange() {
        LocalDate from = LocalDate.of(2027, 1, 4);
        List<Playlist.Entry> entries = List.of(new Playlist.Entry("transit", true, List.of(), from, null, false));

        assertThat(PlaylistRefreshWindows.windows(entries, Map.of("transit", List.of(COMMUTE)), TODAY)).isEmpty();
        // inside the horizon: only from its first date on
        List<RefreshWindow> later = PlaylistRefreshWindows.windows(entries, Map.of("transit", List.of(COMMUTE)),
                LocalDate.of(2026, 12, 30));
        assertThat(intervalAt(later, LocalDateTime.of(2026, 12, 31, 7, 0))).isZero();
        assertThat(intervalAt(later, LocalDateTime.of(2027, 1, 4, 7, 0))).isEqualTo(3);
    }

    @Test
    void aPageOutsideItsRangeOrDisabledAddsNothing() {
        List<Playlist.Entry> entries = List.of(
                new Playlist.Entry("over", true, List.of(), null, LocalDate.of(2026, 12, 18), false),
                new Playlist.Entry("off", false, List.of()));
        Map<String, List<RefreshWindow>> modules = Map.of("over", List.of(COMMUTE), "off", List.of(COMMUTE));

        assertThat(PlaylistRefreshWindows.windows(entries, modules, TODAY)).isEmpty();
    }

    @Test
    void anExclusivePageSuspendsTheModuleWindowsOfOtherPagesOnItsDate() {
        LocalDate visit = LocalDate.of(2026, 12, 22); // Tuesday
        List<Playlist.Entry> entries = List.of(
                new Playlist.Entry("transit", true, List.of()),
                new Playlist.Entry("visit", true, List.of(new PageWindow(7 * 60, 9 * 60, ALL)), visit, visit, true));
        List<RefreshWindow> windows = PlaylistRefreshWindows.windows(entries, Map.of("transit", List.of(COMMUTE)),
                TODAY);

        assertThat(intervalAt(windows, LocalDateTime.of(2026, 12, 21, 7, 30))).isEqualTo(3); // Monday as usual
        assertThat(intervalAt(windows, LocalDateTime.of(2026, 12, 22, 6, 30))).isEqualTo(3); // before the visit window
        assertThat(intervalAt(windows, LocalDateTime.of(2026, 12, 22, 7, 30))).isZero(); // the visit page only
        assertThat(intervalAt(windows, LocalDateTime.of(2026, 12, 23, 7, 30))).isEqualTo(3);
    }

    @Test
    void theModuleWindowsOfAnExclusivePageKeepItsRange() {
        LocalDate visit = LocalDate.of(2026, 12, 22);
        List<Playlist.Entry> entries = List.of(new Playlist.Entry("visit", true, List.of(), visit, visit, true));
        List<RefreshWindow> windows = PlaylistRefreshWindows.windows(entries, Map.of("visit", List.of(COMMUTE)),
                TODAY);

        assertThat(windows).containsExactly(new RefreshWindow(WEEKDAYS, 380, 480, 3, visit, visit));
    }

    @Test
    void aModuleWindowsOwnRangeIsIntersectedWithThePagesRange() {
        RefreshWindow own = new RefreshWindow(ALL, 0, 60, 5, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 30));
        assertThat(PlaylistRefreshWindows.clip(own, LocalDate.of(2026, 12, 25), null))
                .isEqualTo(new RefreshWindow(ALL, 0, 60, 5, LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 30)));
        assertThat(PlaylistRefreshWindows.clip(own, LocalDate.of(2027, 1, 1), null)).isNull();
    }

    @Test
    void manyDistinctWindowsAroundExclusivePagesStayBounded() {
        // 25 exclusive pages fill every other quarter hour; 25 normal pages with 20 distinct windows each
        Random random = new Random(7);
        List<Playlist.Entry> entries = new ArrayList<>();
        int slot = 0;
        for (int p = 0; p < 25; p++) {
            List<PageWindow> windows = new ArrayList<>();
            for (int w = 0; w < 20; w++) {
                int start = (slot++ % 48) * 30;
                windows.add(new PageWindow(start, start + 15, ALL));
            }
            entries.add(new Playlist.Entry("x" + p, true, windows, null, null, true));
        }
        for (int p = 0; p < 25; p++) {
            List<PageWindow> windows = new ArrayList<>();
            for (int w = 0; w < 20; w++) {
                int start = random.nextInt(1400);
                windows.add(new PageWindow(start, start + 1 + random.nextInt(1439 - start), ALL,
                        1 + random.nextInt(30)));
            }
            entries.add(new Playlist.Entry("n" + p, true, windows, null, null, false));
        }
        List<RefreshWindow> windows = PlaylistRefreshWindows.windows(entries, TODAY);

        // two range pieces per window plus the per-date runs, which are bounded by the minutes of a day
        assertThat(windows.size()).isLessThanOrEqualTo(500 * 2 + WindowSchedule.HORIZON_DAYS * 1440);
        assertThat(windows.size()).isLessThan(500 * WindowSchedule.HORIZON_DAYS);
    }
}
