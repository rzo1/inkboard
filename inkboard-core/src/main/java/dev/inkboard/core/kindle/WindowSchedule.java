package dev.inkboard.core.kindle;

import dev.inkboard.core.target.QuietHours;
import dev.inkboard.spi.schedule.RefreshWindow;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;

/**
 * Turns the refresh windows of the modules ({@link RefreshWindow}, wall times of the target) plus the
 * baseline expression of the refresh hint into the expressions of the device's schedule. Pure logic.
 *
 * <p>Inside a window the device fetches on every minute that is a multiple of the window's interval
 * (rounded down to a divisor of an hour: 1, 2, 3, 4, 5, 6, 10, 12, 15, 20, 30, 60) and at the window's
 * first minute; outside it follows the baseline. The device also wakes up once at the window's end minute
 * (the first minute after it, end exclusive), so the first image after a window shows the state outside it
 * (e.g. an empty departure board or "next: Mon 06:30") instead of the last board inside the window staying
 * on screen until the next baseline refresh. Windows whose interval is not shorter than the baseline
 * period add nothing and are dropped. Overlapping windows: the shorter interval wins.
 *
 * <p>The device's dialect ({@link CronSchedule}) has no {@code A-B/N}, so a run such as 06:20-07:50 every
 * 3 minutes becomes {@code 20,23,...,59 6 * * 1-5;*}{@code /3 7 * * 1-5} (minute lists for partial hours,
 * {@code * /N} for whole hours). At most {@value #MAX_WINDOW_EXPRESSIONS} expressions (16 minus the
 * baseline) and {@link CronSchedule#MAX_HEADER} characters are allowed. If the exact form is longer, it
 * is coarsened step by step, always to a <em>superset</em> of the dense minutes (never fewer refreshes
 * inside a window): (1) all days get the union of the windows, (2) per day one span from the first to
 * the last dense minute, (3) whole hours of that span.
 *
 * <p><b>Quiet hours</b> (M9, battery): the baseline has no wake-ups inside the target's {@link QuietHours} and one
 * wake-up at their end minute ({@link #baseline}); refresh windows still apply inside them ("unless a window says
 * otherwise"), there even with an interval that is not shorter than the baseline period.
 */
public final class WindowSchedule {

    /**
     * Days from the target's current date for which windows with a date range are written out (8: the coming week
     * plus the rest of today, so the battery estimate's 7 days see them).
     */
    public static final int HORIZON_DAYS = 8;

    /** 16 expressions of the device minus the baseline. */
    public static final int MAX_WINDOW_EXPRESSIONS = CronSchedule.MAX_EXPRESSIONS - 1;

    private static final int[] STEPS = {1, 2, 3, 4, 5, 6, 10, 12, 15, 20, 30, 60};
    private static final int DAY = RefreshWindow.MINUTES_PER_DAY;
    /**
     * Profile value of a single end-of-window wake-up minute: larger than every step, so a run of it fires only
     * at its first minute and the coarsening steps (minimum per minute or day) prefer any real interval.
     */
    private static final int END_MARK = 61;

    private WindowSchedule() {
    }

    /** The largest divisor of 60 that is not longer than the interval. */
    public static int step(int intervalMinutes) {
        int best = 1;
        for (int step : STEPS) {
            if (step <= intervalMinutes) {
                best = step;
            }
        }
        return best;
    }

    /**
     * The expressions: the baseline first, then the window expressions.
     *
     * @param baseline        the baseline expression ({@link RefreshHintSchedule#expression})
     * @param baselineMinutes its period in minutes
     */
    public static List<String> expressions(String baseline, int baselineMinutes, List<RefreshWindow> windows) {
        return expressions(List.of(baseline), baselineMinutes, null, windows);
    }

    /**
     * The expressions: the baseline expressions first ({@link #baseline}), then the window expressions. Only for
     * windows without a date range ({@link #expressions(List, int, QuietHours, List, LocalDate)} otherwise).
     *
     * @param quiet the target's quiet hours, or {@code null}
     */
    public static List<String> expressions(List<String> baseline, int baselineMinutes, QuietHours quiet,
            List<RefreshWindow> windows) {
        return expressions(baseline, baselineMinutes, quiet, windows, null);
    }

    /**
     * The expressions: the baseline expressions first ({@link #baseline}), then the window expressions.
     *
     * <p>Windows with a date range ({@link RefreshWindow#dated()}): one whose range covers all
     * {@value #HORIZON_DAYS} days from {@code today} counts as a weekly window; one that does not touch them is
     * left out; the others become expressions for their concrete dates in those days (day of month and month,
     * day of week {@code *}; a range over New Year gives one expression group per month). The server sends the
     * schedule with every image, so only the upcoming occurrences are needed: the device fetches again long
     * before the horizon ends (at least once per baseline period or at the end of the quiet hours).
     *
     * @param quiet the target's quiet hours, or {@code null}
     * @param today the target's local date at the time the schedule is made; required if a window has a date range
     */
    public static List<String> expressions(List<String> baseline, int baselineMinutes, QuietHours quiet,
            List<RefreshWindow> windows, LocalDate today) {
        List<String> result = new ArrayList<>(baseline);
        Profile profile = profile(windows, baselineMinutes, quiet, today);
        List<String> dense = profile.exact();
        int budget = CronSchedule.MAX_HEADER;
        for (String expression : baseline) {
            budget -= expression.length() + 1;
        }
        int maxExpressions = CronSchedule.MAX_EXPRESSIONS - baseline.size();
        if (!fits(dense, budget, maxExpressions)) {
            Profile union = profile.union();
            dense = union.exact();
            if (!fits(dense, budget, maxExpressions)) {
                Profile spans = union.spans();
                dense = spans.exact();
                if (!fits(dense, budget, maxExpressions)) {
                    dense = spans.wholeHours();
                }
            }
        }
        result.addAll(dense);
        return result;
    }

    /** True if {@link #expressions(List, int, QuietHours, List)} gives the exact form (no coarsening needed). */
    static boolean exact(List<String> baseline, int baselineMinutes, QuietHours quiet, List<RefreshWindow> windows) {
        int budget = CronSchedule.MAX_HEADER;
        for (String expression : baseline) {
            budget -= expression.length() + 1;
        }
        return fits(profile(windows, baselineMinutes, quiet, null).exact(), budget,
                CronSchedule.MAX_EXPRESSIONS - baseline.size());
    }

    /**
     * The baseline expressions of a refresh hint: without quiet hours the single expression of
     * {@link RefreshHintSchedule#expression}; with quiet hours the same minutes outside them, plus the quiet hours'
     * end minute (so the first image of the morning comes at once), as one expression per group of hours with the
     * same minutes (e.g. {@code *}{@code /30 5-22 * * *}). Every expression has {@code *} for day of month and day
     * of week; the one with the most hours comes first.
     */
    public static List<String> baseline(int refreshSeconds, QuietHours quiet) {
        if (quiet == null) {
            return List.of(RefreshHintSchedule.expression(refreshSeconds));
        }
        int period = RefreshHintSchedule.periodMinutes(refreshSeconds);
        boolean[] wake = new boolean[DAY];
        for (int minute = 0; minute < DAY; minute++) {
            wake[minute] = minute % period == 0 && !quiet.contains(minute);
        }
        wake[quiet.endMinute()] = true;
        // minute field per hour; hours with the same field share an expression
        Map<String, List<Integer>> hoursByField = new LinkedHashMap<>();
        for (int hour = 0; hour < 24; hour++) {
            List<Integer> minutes = new ArrayList<>();
            for (int minute = 0; minute < 60; minute++) {
                if (wake[hour * 60 + minute]) {
                    minutes.add(minute);
                }
            }
            if (!minutes.isEmpty()) {
                hoursByField.computeIfAbsent(baselineMinuteField(minutes), key -> new ArrayList<>()).add(hour);
            }
        }
        List<Map.Entry<String, List<Integer>>> groups = new ArrayList<>(hoursByField.entrySet());
        // the group with the most hours first: env.sh's REFRESH_SCHEDULE (device without the wrapper) is that one
        groups.sort((a, b) -> Integer.compare(b.getValue().size(), a.getValue().size()));
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> group : groups) {
            result.add(group.getKey() + " " + list(group.getValue()) + " * * *");
        }
        return result;
    }

    private static String baselineMinuteField(List<Integer> minutes) {
        for (int step : STEPS) {
            if (minutes.size() == 60 / step && minutes.getFirst() == 0 && allMultiples(minutes, step)) {
                return minutes(step);
            }
        }
        return list(minutes);
    }

    /** A comma list of numbers with runs of three or more written as ranges ({@code 0,6-22}). */
    private static String list(List<Integer> values) {
        StringJoiner parts = new StringJoiner(",");
        int i = 0;
        while (i < values.size()) {
            int j = i;
            while (j + 1 < values.size() && values.get(j + 1) == values.get(j) + 1) {
                j++;
            }
            if (j - i >= 2) {
                parts.add(values.get(i) + "-" + values.get(j));
            } else {
                for (int k = i; k <= j; k++) {
                    parts.add(Integer.toString(values.get(k)));
                }
            }
            i = j + 1;
        }
        return parts.toString();
    }

    /**
     * The shortest interval of a window active at this local wall time, or 0 if none: the same
     * minutes as the expressions (wall-time semantics, overnight windows by their start day).
     */
    public static int intervalAt(List<RefreshWindow> windows, LocalDateTime local, int baselineMinutes) {
        return intervalAt(windows, local, baselineMinutes, null);
    }

    /**
     * {@link #intervalAt(List, LocalDateTime, int)} with quiet hours (windows count inside them at any interval). A
     * window with a date range counts only if {@code local}'s date is in it.
     */
    public static int intervalAt(List<RefreshWindow> windows, LocalDateTime local, int baselineMinutes,
            QuietHours quiet) {
        List<RefreshWindow> today = windows.stream().filter(window -> window.onDate(local.toLocalDate()))
                .map(RefreshWindow::weekly).toList();
        int[][] profile = profile(today, baselineMinutes, quiet);
        return profile[local.getDayOfWeek().getValue() - 1][local.getHour() * 60 + local.getMinute()];
    }

    private static boolean fits(List<String> expressions, int budget, int maxExpressions) {
        if (expressions.size() > maxExpressions) {
            return false;
        }
        int length = 0;
        for (String expression : expressions) {
            length += expression.length() + 1;
        }
        return length <= budget;
    }

    /** Per weekday (0 = Monday) and minute of the day: the shortest dense interval, 0 = none. */
    static int[][] profile(List<RefreshWindow> windows, int baselineMinutes) {
        return profile(windows, baselineMinutes, null);
    }

    /**
     * With quiet hours: a window whose interval is not shorter than the baseline period still counts for its minutes
     * inside the quiet hours (there is no baseline then).
     */
    static int[][] profile(List<RefreshWindow> windows, int baselineMinutes, QuietHours quiet) {
        int[][] profile = new int[7][DAY];
        for (RefreshWindow window : windows) {
            int step = step(window.intervalMinutes());
            if (!counts(window, step, baselineMinutes, quiet)) {
                continue;
            }
            QuietHours only = step >= baselineMinutes ? quiet : null;
            for (DayOfWeek day : window.days()) {
                int d = day.getValue() - 1;
                if (window.endMinute() > window.startMinute()) {
                    fill(profile[d], window.startMinute(), window.endMinute(), step, only);
                } else {
                    fill(profile[d], window.startMinute(), DAY, step, only);
                    fill(profile[(d + 1) % 7], 0, window.endMinute(), step, only);
                }
            }
        }
        return profile;
    }

    /** A window adds wake-ups if it is denser than the baseline or reaches into the quiet hours. */
    private static boolean counts(RefreshWindow window, int step, int baselineMinutes, QuietHours quiet) {
        if (step < baselineMinutes) {
            return true;
        }
        if (quiet == null) {
            return false;
        }
        int length = Math.floorMod(window.endMinute() - window.startMinute() - 1, DAY) + 1;
        for (int i = 0; i < length; i++) {
            if (quiet.contains(window.startMinute() + i)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The profile plus one wake-up at the end minute of every window that counts (its own minute stays free if
     * another window covers it anyway); overnight windows end on the following day, a window ending at 24:00 at
     * 00:00 of the next day.
     */
    static int[][] withWindowEnds(int[][] profile, List<RefreshWindow> windows, int baselineMinutes) {
        return withWindowEnds(profile, windows, baselineMinutes, null);
    }

    static int[][] withWindowEnds(int[][] profile, List<RefreshWindow> windows, int baselineMinutes,
            QuietHours quiet) {
        int[][] result = new int[7][];
        for (int d = 0; d < 7; d++) {
            result[d] = profile[d].clone();
        }
        for (RefreshWindow window : windows) {
            if (!counts(window, step(window.intervalMinutes()), baselineMinutes, quiet)) {
                continue;
            }
            for (DayOfWeek day : window.days()) {
                int endDay = day.getValue() - 1;
                int end = window.endMinute();
                if (end <= window.startMinute()) {
                    endDay = (endDay + 1) % 7; // overnight
                }
                if (end >= DAY) {
                    end -= DAY;
                    endDay = (endDay + 1) % 7;
                }
                if (result[endDay][end] == 0) {
                    result[endDay][end] = END_MARK;
                }
            }
        }
        return result;
    }

    /**
     * The dense minutes: per weekday (0 = Monday) and, for windows with a date range, per concrete date of the
     * horizon. Values as in {@link #profile(List, int, QuietHours)}, including the end-of-window marks.
     */
    private record Profile(int[][] weekly, Map<LocalDate, int[]> dated) {

        List<String> exact() {
            List<String> result = new ArrayList<>(WindowSchedule.exact(weekly));
            result.addAll(exactDated(dated));
            return result;
        }

        Profile union() {
            return new Profile(WindowSchedule.union(weekly), unionDated(dated));
        }

        Profile spans() {
            Map<LocalDate, int[]> spans = new TreeMap<>();
            dated.forEach((date, day) -> spans.put(date, span(day)));
            return new Profile(WindowSchedule.spans(weekly), spans);
        }

        List<String> wholeHours() {
            List<String> result = new ArrayList<>(WindowSchedule.wholeHours(weekly));
            for (Map.Entry<String, List<LocalDate>> group : datedGroups(dated).entrySet()) {
                int[] day = dated.get(group.getValue().getFirst());
                for (String tail : dateTails(group.getValue())) {
                    result.add(wholeHoursOf(day, tail));
                }
            }
            return result;
        }
    }

    /** The profile of all windows; {@code today} may be {@code null} only if no window has a date range. */
    private static Profile profile(List<RefreshWindow> windows, int baselineMinutes, QuietHours quiet,
            LocalDate today) {
        List<RefreshWindow> weekly = new ArrayList<>();
        List<RefreshWindow> dated = new ArrayList<>();
        for (RefreshWindow window : windows) {
            if (!window.dated()) {
                weekly.add(window);
                continue;
            }
            if (today == null) {
                throw new IllegalArgumentException("a window with a date range needs the current date");
            }
            LocalDate last = today.plusDays(HORIZON_DAYS - 1);
            if (window.onDate(today) && window.onDate(last)) {
                weekly.add(window.weekly()); // the whole horizon is in the range: every week until the next fetch
            } else if (!(window.lastDate() != null && window.lastDate().isBefore(today)
                    || window.firstDate() != null && window.firstDate().isAfter(last))) {
                dated.add(window);
            }
        }
        int[][] weeklyProfile = withWindowEnds(profile(weekly, baselineMinutes, quiet), weekly, baselineMinutes, quiet);
        Map<LocalDate, int[]> datedProfile = new TreeMap<>();
        for (RefreshWindow window : dated) {
            int step = step(window.intervalMinutes());
            if (!counts(window, step, baselineMinutes, quiet)) {
                continue;
            }
            // a window at or above the baseline period counts only inside the quiet hours
            QuietHours only = step >= baselineMinutes ? quiet : null;
            boolean[] startsOn = new boolean[7];
            window.days().forEach(day -> startsOn[day.getValue() - 1] = true);
            // from the day before (an overnight part or a 24:00 end reaches into today) to the last horizon day,
            // limited to the window's range plus the day after it (its end mark); no allocation per minute
            LocalDate from = today.minusDays(1);
            if (window.firstDate() != null && window.firstDate().isAfter(from)) {
                from = window.firstDate();
            }
            LocalDate end = today.plusDays(HORIZON_DAYS);
            if (window.lastDate() != null && window.lastDate().plusDays(2).isBefore(end)) {
                end = window.lastDate().plusDays(2);
            }
            boolean previous = false;
            for (LocalDate date = from; date.isBefore(end); date = date.plusDays(1)) {
                boolean inHorizon = !date.isBefore(today);
                int d = date.getDayOfWeek().getValue() - 1;
                boolean inRange = window.onDate(date);
                for (int minute = 0; minute < DAY; minute++) {
                    boolean active = inRange && rawActive(window, startsOn, d, minute);
                    if (inHorizon && active && (only == null || only.contains(minute))) {
                        int[] day = datedProfile.computeIfAbsent(date, key -> new int[DAY]);
                        day[minute] = day[minute] == 0 || day[minute] == END_MARK ? step
                                : Math.min(day[minute], step);
                    }
                    if (inHorizon && previous && !active) {
                        // the first minute after the window (its end, or the end of the date range)
                        int[] day = datedProfile.computeIfAbsent(date, key -> new int[DAY]);
                        if (day[minute] == 0) {
                            day[minute] = END_MARK;
                        }
                    }
                    previous = active;
                }
            }
        }
        return new Profile(weeklyProfile, datedProfile);
    }

    /**
     * Whether the window is active at this minute of weekday {@code d} (0 = Monday), regardless of interval, quiet
     * hours and date range: started that day, or overnight from the day before.
     */
    private static boolean rawActive(RefreshWindow window, boolean[] startsOn, int d, int minute) {
        if (window.endMinute() > window.startMinute()) {
            return startsOn[d] && minute >= window.startMinute() && minute < window.endMinute();
        }
        return startsOn[d] && minute >= window.startMinute() || startsOn[(d + 6) % 7] && minute < window.endMinute();
    }

    /** Dates with identical profiles, in date order. */
    private static Map<String, List<LocalDate>> datedGroups(Map<LocalDate, int[]> dated) {
        Map<String, List<LocalDate>> groups = new LinkedHashMap<>();
        dated.forEach((date, day) -> {
            if (!empty(day)) {
                groups.computeIfAbsent(Arrays.toString(day), key -> new ArrayList<>()).add(date);
            }
        });
        return groups;
    }

    /**
     * Day of month, month and day of week for a group of dates: one tail per month (the horizon is shorter than a
     * month, so a month number cannot stand for two different months of it), e.g. {@code 30,31 12 *} and
     * {@code 1 1 *} over New Year.
     */
    private static List<String> dateTails(List<LocalDate> dates) {
        Map<Integer, List<Integer>> byMonth = new LinkedHashMap<>();
        for (LocalDate date : dates) {
            byMonth.computeIfAbsent(date.getMonthValue(), key -> new ArrayList<>()).add(date.getDayOfMonth());
        }
        List<String> tails = new ArrayList<>();
        byMonth.forEach((month, days) -> tails.add(list(days.stream().sorted().toList()) + " " + month + " *"));
        return tails;
    }

    private static List<String> exactDated(Map<LocalDate, int[]> dated) {
        List<String> result = new ArrayList<>();
        for (List<LocalDate> dates : datedGroups(dated).values()) {
            int[] day = dated.get(dates.getFirst());
            for (String tail : dateTails(dates)) {
                result.addAll(runs(day, tail));
            }
        }
        return result;
    }

    private static Map<LocalDate, int[]> unionDated(Map<LocalDate, int[]> dated) {
        int[] merged = new int[DAY];
        for (int[] day : dated.values()) {
            for (int minute = 0; minute < DAY; minute++) {
                if (day[minute] != 0) {
                    merged[minute] = merged[minute] == 0 ? day[minute] : Math.min(merged[minute], day[minute]);
                }
            }
        }
        Map<LocalDate, int[]> result = new TreeMap<>();
        dated.forEach((date, day) -> result.put(date, empty(day) ? new int[DAY] : merged.clone()));
        return result;
    }

    private static void fill(int[] day, int from, int to, int step) {
        fill(day, from, to, step, null);
    }

    /** Fills [from, to) with the step; with {@code only}, just the minutes inside those quiet hours. */
    private static void fill(int[] day, int from, int to, int step, QuietHours only) {
        for (int minute = from; minute < to; minute++) {
            if (only != null && !only.contains(minute)) {
                continue;
            }
            day[minute] = day[minute] == 0 ? step : Math.min(day[minute], step);
        }
    }

    /** Every day with any window gets the union of all days (shortest interval per minute). */
    private static int[][] union(int[][] profile) {
        int[] merged = new int[DAY];
        for (int[] day : profile) {
            for (int minute = 0; minute < DAY; minute++) {
                if (day[minute] != 0) {
                    merged[minute] = merged[minute] == 0 ? day[minute] : Math.min(merged[minute], day[minute]);
                }
            }
        }
        int[][] result = new int[7][];
        for (int d = 0; d < 7; d++) {
            result[d] = empty(profile[d]) ? new int[DAY] : merged.clone();
        }
        return result;
    }

    /** Per day one span from the first to the last dense minute, with the day's shortest interval. */
    private static int[][] spans(int[][] profile) {
        int[][] result = new int[7][];
        for (int d = 0; d < 7; d++) {
            result[d] = span(profile[d]);
        }
        return result;
    }

    private static int[] span(int[] day) {
        int[] result = new int[DAY];
        int first = -1;
        int last = -1;
        int step = 0;
        for (int minute = 0; minute < DAY; minute++) {
            if (day[minute] != 0) {
                first = first < 0 ? minute : first;
                last = minute;
                step = step == 0 ? day[minute] : Math.min(step, day[minute]);
            }
        }
        if (first >= 0) {
            fill(result, first, last + 1, step);
        }
        return result;
    }

    private static boolean empty(int[] day) {
        for (int value : day) {
            if (value != 0) {
                return false;
            }
        }
        return true;
    }

    /** Days with identical profiles share expressions. */
    private static Map<String, List<Integer>> groups(int[][] profile) {
        Map<String, List<Integer>> groups = new LinkedHashMap<>();
        for (int d = 0; d < 7; d++) {
            if (!empty(profile[d])) {
                groups.computeIfAbsent(Arrays.toString(profile[d]), key -> new ArrayList<>()).add(d);
            }
        }
        return groups;
    }

    private static List<String> exact(int[][] profile) {
        List<String> result = new ArrayList<>();
        for (List<Integer> days : groups(profile).values()) {
            result.addAll(runs(profile[days.getFirst()], "* * " + weekdays(days)));
        }
        return result;
    }

    /** The expressions of one day's dense minutes; {@code tail} is day of month, month and day of week. */
    private static List<String> runs(int[] day, String tail) {
        List<String> result = new ArrayList<>();
        int minute = 0;
        while (minute < DAY) {
            if (day[minute] == 0) {
                minute++;
                continue;
            }
            int start = minute;
            int step = day[minute];
            while (minute < DAY && day[minute] == step) {
                minute++;
            }
            result.addAll(runWithTail(start, minute, step, tail));
        }
        return result;
    }

    /** One expression per day group: {@code * /step} over every hour the day's dense minutes touch. */
    private static List<String> wholeHours(int[][] profile) {
        List<String> result = new ArrayList<>();
        for (List<Integer> days : groups(profile).values()) {
            result.add(wholeHoursOf(profile[days.getFirst()], "* * " + weekdays(days)));
        }
        return result;
    }

    private static String wholeHoursOf(int[] day, String tail) {
        int first = -1;
        int last = -1;
        int step = 60;
        for (int minute = 0; minute < DAY; minute++) {
            if (day[minute] != 0) {
                first = first < 0 ? minute : first;
                last = minute;
                step = Math.min(step, day[minute]);
            }
        }
        return minutes(step) + " " + range(first / 60, last / 60) + " " + tail;
    }

    /** Expressions firing at {@code start} and at every multiple of {@code step} in [start, end). */
    static List<String> run(int start, int end, int step, String dow) {
        return runWithTail(start, end, step, "* * " + dow);
    }

    private static List<String> runWithTail(int start, int end, int step, String tail) {
        List<String> result = new ArrayList<>();
        int firstHour = start / 60;
        int lastHour = (end - 1) / 60;
        String previous = null;
        int groupStart = firstHour;
        for (int hour = firstHour; hour <= lastHour + 1; hour++) {
            String current = hour <= lastHour ? minuteField(hourMinutes(hour, start, end, step), step) : null;
            if (previous != null && !previous.equals(current)) {
                result.add(previous + " " + range(groupStart, hour - 1) + " " + tail);
            }
            if (previous == null || !previous.equals(current)) {
                groupStart = hour;
            }
            previous = current;
        }
        return result;
    }

    private static List<Integer> hourMinutes(int hour, int start, int end, int step) {
        List<Integer> minutes = new ArrayList<>();
        int from = Math.max(start, hour * 60);
        int to = Math.min(end, hour * 60 + 60);
        for (int minute = from; minute < to; minute++) {
            if (minute == start || minute % step == 0) {
                minutes.add(minute % 60);
            }
        }
        return minutes;
    }

    private static String minuteField(List<Integer> minutes, int step) {
        if (minutes.size() == 60 / step && minutes.getFirst() == 0 && allMultiples(minutes, step)) {
            return minutes(step);
        }
        if (minutes.size() > 1 && minutes.getLast() - minutes.getFirst() == minutes.size() - 1) {
            return minutes.getFirst() + "-" + minutes.getLast();
        }
        StringJoiner list = new StringJoiner(",");
        minutes.forEach(minute -> list.add(Integer.toString(minute)));
        return list.toString();
    }

    private static boolean allMultiples(List<Integer> minutes, int step) {
        for (int minute : minutes) {
            if (minute % step != 0) {
                return false;
            }
        }
        return true;
    }

    private static String minutes(int step) {
        return switch (step) {
            case 1 -> "*";
            case 60 -> "0";
            default -> "*/" + step;
        };
    }

    private static String range(int from, int to) {
        return from == to ? Integer.toString(from) : from + "-" + to;
    }

    /** Cron day of week (0 = Sunday) of our day indexes (0 = Monday), with ranges. */
    private static String weekdays(List<Integer> days) {
        if (days.size() == 7) {
            return "*";
        }
        boolean[] cron = new boolean[7];
        for (int d : days) {
            cron[(d + 1) % 7] = true;
        }
        StringJoiner parts = new StringJoiner(",");
        int i = 0;
        while (i < 7) {
            if (!cron[i]) {
                i++;
                continue;
            }
            int from = i;
            while (i < 7 && cron[i]) {
                i++;
            }
            parts.add(range(from, i - 1));
        }
        return parts.toString();
    }
}
