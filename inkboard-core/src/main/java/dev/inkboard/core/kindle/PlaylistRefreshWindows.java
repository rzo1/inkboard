package dev.inkboard.core.kindle;

import dev.inkboard.spi.schedule.RefreshWindow;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The refresh windows that depend on the playlist: a page window with its own refresh interval
 * ({@link PageWindow#refreshMinutes()}), and the windows the modules contribute for the widgets of a page
 * (e.g. transit), each asking for its interval while it is active <em>and its page is eligible by date</em>
 * (enabled, inside its date range, and not pushed aside by an eligible exclusive page). Pure logic.
 *
 * <p>The windows are the input of {@link WindowSchedule}. Exactness:
 * <ul>
 *   <li>an exclusive page, or any page while no exclusive page can be eligible in the horizon: the window with
 *       the page's date range ({@link RefreshWindow#firstDate()}..{@link RefreshWindow#lastDate()}, wall-clock
 *       dates, the same rule as the page's eligibility; a module window's own range is intersected with it);</li>
 *   <li>a non-exclusive page on a date of the horizon on which an exclusive page is eligible at some minute: the
 *       window's range is split around that date, and on the date itself the minutes in which the window is
 *       active and no exclusive page is eligible are merged over <em>all</em> such windows (shortest interval per
 *       minute) and become single-date windows, one per run of equal interval.</li>
 * </ul>
 * Cost: each window is split into at most (blocked dates + 1) pieces, and the per-date runs are bounded by the
 * minutes of the day, not by the number of windows (adversary r1: one run per window per date exploded to
 * 193 000 windows for a valid playlist). Expired pages and pages whose range starts after the horizon contribute
 * nothing; the server sends the schedule with every image, so the next fetches pick them up in time.
 */
public final class PlaylistRefreshWindows {

    private static final int DAY = RefreshWindow.MINUTES_PER_DAY;

    private PlaylistRefreshWindows() {
    }

    /**
     * The page windows with a refresh interval only (no module windows).
     *
     * @param entries the playlist
     * @param today   the target's local date now
     */
    public static List<RefreshWindow> windows(List<Playlist.Entry> entries, LocalDate today) {
        return windows(entries, Map.of(), today);
    }

    /**
     * @param entries       the playlist
     * @param moduleWindows per page id: the windows the modules contribute for the widgets of that page (without
     *                      the page's date range; it is applied here)
     * @param today         the target's local date now
     */
    public static List<RefreshWindow> windows(List<Playlist.Entry> entries,
            Map<String, List<RefreshWindow>> moduleWindows, LocalDate today) {
        LocalDate last = today.plusDays(WindowSchedule.HORIZON_DAYS - 1);
        List<Playlist.Entry> relevant = entries.stream()
                .filter(entry -> entry.enabled() && !entry.expired(today)
                        && (entry.validFrom() == null || !entry.validFrom().isAfter(last)))
                .toList();
        List<RefreshWindow> exclusive = new ArrayList<>();
        List<RefreshWindow> shared = new ArrayList<>();
        for (Playlist.Entry entry : relevant) {
            List<RefreshWindow> target = entry.exclusive() ? exclusive : shared;
            for (PageWindow window : entry.windows()) {
                if (window.refreshMinutes() != null) {
                    target.add(new RefreshWindow(window.days(), window.startMinute(), window.endMinute(),
                            window.refreshMinutes(), entry.validFrom(), entry.validUntil()));
                }
            }
            for (RefreshWindow window : moduleWindows.getOrDefault(entry.pageId(), List.of())) {
                RefreshWindow clipped = clip(window, entry.validFrom(), entry.validUntil());
                if (clipped != null) {
                    target.add(clipped);
                }
            }
        }
        if (exclusive.isEmpty() && shared.isEmpty()) {
            return List.of();
        }
        Map<LocalDate, boolean[]> blocked = blocked(relevant.stream().filter(Playlist.Entry::exclusive).toList(),
                today, last);
        List<RefreshWindow> result = new ArrayList<>(exclusive);
        if (blocked.isEmpty()) {
            result.addAll(shared);
            return result;
        }
        Map<LocalDate, int[]> free = new TreeMap<>();
        for (RefreshWindow window : shared) {
            result.addAll(around(window, blocked, free));
        }
        free.forEach((date, minutes) -> result.addAll(runs(date, minutes)));
        return result;
    }

    /** The window limited to the page's date range, or {@code null} if the two ranges do not meet. */
    static RefreshWindow clip(RefreshWindow window, LocalDate from, LocalDate until) {
        LocalDate first = later(window.firstDate(), from);
        LocalDate last = earlier(window.lastDate(), until);
        if (first != null && last != null && first.isAfter(last)) {
            return null;
        }
        return new RefreshWindow(window.days(), window.startMinute(), window.endMinute(), window.intervalMinutes(),
                first, last);
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return a == null ? b : b == null || a.isAfter(b) ? a : b;
    }

    private static LocalDate earlier(LocalDate a, LocalDate b) {
        return a == null ? b : b == null || a.isBefore(b) ? a : b;
    }

    /** Per horizon date with at least one: the minutes in which some exclusive page is eligible. */
    private static Map<LocalDate, boolean[]> blocked(List<Playlist.Entry> exclusive, LocalDate today, LocalDate last) {
        Map<LocalDate, boolean[]> blocked = new TreeMap<>();
        if (exclusive.isEmpty()) {
            return blocked;
        }
        for (LocalDate date = today; !date.isAfter(last); date = date.plusDays(1)) {
            boolean[] minutes = new boolean[DAY];
            for (Playlist.Entry entry : exclusive) {
                if (!entry.onDate(date)) {
                    continue;
                }
                if (entry.windows().isEmpty()) {
                    Arrays.fill(minutes, true);
                    break;
                }
                for (PageWindow window : entry.windows()) {
                    mark(window.days(), window.startMinute(), window.endMinute(), date, minutes);
                }
            }
            if (anyTrue(minutes)) {
                blocked.put(date, minutes);
            }
        }
        return blocked;
    }

    /**
     * Marks the minutes of {@code date} in which a window with these days and times is active (wall-time
     * semantics: started today, or overnight from yesterday). Returns whether any minute was marked.
     */
    private static boolean mark(Set<DayOfWeek> days, int start, int end, LocalDate date, boolean[] minutes) {
        DayOfWeek day = date.getDayOfWeek();
        boolean any = false;
        if (end > start) {
            if (days.contains(day)) {
                Arrays.fill(minutes, start, end, true);
                any = true;
            }
        } else {
            if (days.contains(day)) {
                Arrays.fill(minutes, start, DAY, true);
                any = true;
            }
            if (days.contains(day.minus(1))) {
                Arrays.fill(minutes, 0, end, true);
                any = true;
            }
        }
        return any;
    }

    private static boolean anyTrue(boolean[] minutes) {
        for (boolean minute : minutes) {
            if (minute) {
                return true;
            }
        }
        return false;
    }

    /**
     * A non-exclusive page's window around the blocked dates: its date range without them (at most one piece per
     * blocked date plus one); on each blocked date in its range, the minutes in which it is active and no exclusive
     * page is eligible go into {@code free} (shortest interval per minute).
     */
    private static List<RefreshWindow> around(RefreshWindow window, Map<LocalDate, boolean[]> blocked,
            Map<LocalDate, int[]> free) {
        List<RefreshWindow> result = new ArrayList<>();
        LocalDate from = window.firstDate();
        boolean[] active = new boolean[DAY];
        for (Map.Entry<LocalDate, boolean[]> day : blocked.entrySet()) {
            LocalDate date = day.getKey();
            if (!window.onDate(date)) {
                continue;
            }
            LocalDate before = date.minusDays(1);
            if (from == null || !from.isAfter(before)) {
                result.add(dated(window, from, before));
            }
            from = date.plusDays(1);
            Arrays.fill(active, false);
            if (!mark(window.days(), window.startMinute(), window.endMinute(), date, active)) {
                continue;
            }
            boolean[] taken = day.getValue();
            int[] minutes = null;
            for (int minute = 0; minute < DAY; minute++) {
                if (active[minute] && !taken[minute]) {
                    if (minutes == null) {
                        minutes = free.computeIfAbsent(date, key -> new int[DAY]);
                    }
                    int interval = window.intervalMinutes();
                    minutes[minute] = minutes[minute] == 0 ? interval : Math.min(minutes[minute], interval);
                }
            }
        }
        if (from == null || window.lastDate() == null || !from.isAfter(window.lastDate())) {
            result.add(dated(window, from, window.lastDate()));
        }
        return result;
    }

    /** One single-date window per run of minutes with the same interval. */
    private static List<RefreshWindow> runs(LocalDate date, int[] minutes) {
        List<RefreshWindow> result = new ArrayList<>();
        int minute = 0;
        while (minute < DAY) {
            int interval = minutes[minute];
            if (interval == 0) {
                minute++;
                continue;
            }
            int start = minute;
            while (minute < DAY && minutes[minute] == interval) {
                minute++;
            }
            result.add(new RefreshWindow(Set.of(date.getDayOfWeek()), start, minute, interval, date, date));
        }
        return result;
    }

    private static RefreshWindow dated(RefreshWindow window, LocalDate from, LocalDate until) {
        return new RefreshWindow(window.days(), window.startMinute(), window.endMinute(), window.intervalMinutes(),
                from, until);
    }
}
