package dev.inkboard.core.kindle.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.PageWindow;
import dev.inkboard.core.kindle.Playlist;
import dev.inkboard.core.kindle.PlaylistRefreshWindows;
import dev.inkboard.core.kindle.WindowSchedule;
import dev.inkboard.core.target.PlaylistJson;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.spi.schedule.RefreshWindow;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Adversary (playlist dates, round 1): a playlist that passes validation (50 pages, 20 windows each) makes the
 * schedule computation explode. Half the pages are exclusive with many short windows, the other half have refresh
 * windows; {@code PlaylistRefreshWindows.around} then emits one {@link RefreshWindow} per free run per blocked date per
 * window (193 000 windows), and {@code WindowSchedule.profile} allocates two 7x1440 arrays and walks 9x1440 minutes
 * for each of them. Measured: ~0.5 s for the windows plus ~6 s for the expressions, and the Kindle request computes
 * the schedule at least twice (image response and rememberSchedule) plus the status page per target.
 */
class PlaylistScheduleCostAdversaryTest {

    private static final Set<DayOfWeek> ALL = EnumSet.allOf(DayOfWeek.class);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);

    /** Valid per the API limits: {@value TargetService#MAX_PAGES_PER_TARGET} pages, 20 windows each. */
    private static List<Playlist.Entry> worstValidPlaylist() {
        assertThat(TargetService.MAX_PAGES_PER_TARGET).isEqualTo(50);
        assertThat(PlaylistJson.MAX_WINDOWS_PER_ENTRY).isEqualTo(20);
        List<Playlist.Entry> entries = new ArrayList<>();
        int slot = 0;
        for (int p = 0; p < 25; p++) {
            List<PageWindow> windows = new ArrayList<>();
            for (int w = 0; w < 20; w++) {
                int start = (slot++ % 48) * 30; // every other quarter hour belongs to an exclusive page
                windows.add(new PageWindow(start, start + 15, ALL));
            }
            entries.add(new Playlist.Entry("x" + p, true, windows, null, null, true));
        }
        for (int p = 0; p < 25; p++) {
            List<PageWindow> windows = new ArrayList<>();
            for (int w = 0; w < 20; w++) {
                windows.add(new PageWindow(0, PageWindow.END_OF_DAY, ALL, 1 + w % 29));
            }
            entries.add(new Playlist.Entry("n" + p, true, windows, null, null, false));
        }
        return entries;
    }

    @Test
    void theRefreshWindowsOfAValidPlaylistStayProportionalToItsWindows() {
        List<RefreshWindow> windows = PlaylistRefreshWindows.windows(worstValidPlaylist(), TODAY);
        // 1000 page windows over an 8-day horizon: more than one piece per window and horizon day is a blow-up
        assertThat(windows.size()).as("refresh windows for 1000 page windows").isLessThanOrEqualTo(
                1000 * WindowSchedule.HORIZON_DAYS);
    }

    @Test
    void theDeviceScheduleOfAValidPlaylistIsComputedQuickly() {
        List<Playlist.Entry> entries = worstValidPlaylist();
        long start = System.nanoTime();
        List<RefreshWindow> windows = PlaylistRefreshWindows.windows(entries, TODAY);
        WindowSchedule.expressions(WindowSchedule.baseline(1800, null), 30, null, windows, TODAY);
        Duration took = Duration.ofNanos(System.nanoTime() - start);
        // runs on every Kindle fetch (twice) and on the status page; generous bound, measured ~6 s
        assertThat(took).as("schedule computation").isLessThan(Duration.ofSeconds(2));
    }
}
