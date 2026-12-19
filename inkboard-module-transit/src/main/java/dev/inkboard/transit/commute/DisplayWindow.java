package dev.inkboard.transit.commute;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * A daily display window in local time, e.g. Mon–Fri 06:30–08:00.
 *
 * <ul>
 *   <li>{@code end} before {@code start} means the window crosses midnight (22:00–01:00); the weekday set refers
 *       to the day the window <em>starts</em> (Fri 22:00–01:00 runs into Saturday).</li>
 *   <li>An empty weekday set means the window never occurs (the UI requires at least one day; an empty set
 *       is kept valid so a half-edited commute does not break, it just never shows).</li>
 *   <li>{@code start == end} is rejected (ambiguous: empty or 24 h).</li>
 *   <li>{@code end == }{@link LocalTime#MAX} stands for {@code 24:00}: the window ends at midnight after its start
 *       day ({@link #of(Set, String, String)} accepts "24:00"); 00:00–24:00 is a whole day.</li>
 *   <li>DST: wall-time semantics as for the playlist windows (M5): a boundary in the spring gap takes effect at the
 *       first instant after the gap (02:15 → 03:00 CEST), a window covering part of the repeated autumn hour is
 *       active in both passes. A window whose wall times do not exist (02:30–03:00 on the spring change day) does
 *       not occur that day. See {@link CommuteWindows#occurrences(DisplayWindow, java.time.LocalDate,
 *       java.time.LocalDate, java.time.ZoneId)}.</li>
 * </ul>
 */
public record DisplayWindow(Set<DayOfWeek> days, LocalTime start, LocalTime end) {

    public static final Set<DayOfWeek> WORKDAYS = Set.copyOf(EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY));
    public static final Set<DayOfWeek> EVERY_DAY = Set.copyOf(EnumSet.allOf(DayOfWeek.class));

    public DisplayWindow {
        days = days == null || days.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(days));
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (start.equals(end)) {
            throw new IllegalArgumentException("window start and end must differ");
        }
    }

    /** {@code HH:mm} times; the end may be {@code 24:00}. */
    public static DisplayWindow of(Set<DayOfWeek> days, String start, String end) {
        return new DisplayWindow(days, LocalTime.parse(start), "24:00".equals(end) ? LocalTime.MAX : LocalTime.parse(end));
    }

    /**
     * From minutes of the day as stored: {@code startMinute} 0..1439, {@code endMinute} 1..1440 (1440 = 24:00).
     */
    public static DisplayWindow ofMinutes(Set<DayOfWeek> days, int startMinute, int endMinute) {
        if (startMinute < 0 || startMinute > 1439 || endMinute < 1 || endMinute > 1440) {
            throw new IllegalArgumentException("start must be 00:00..23:59, end 00:01..24:00");
        }
        LocalTime end = endMinute == 1440 ? LocalTime.MAX : LocalTime.of(endMinute / 60, endMinute % 60);
        return new DisplayWindow(days, LocalTime.of(startMinute / 60, startMinute % 60), end);
    }

    /** The end is 24:00 (midnight after the start day). */
    public boolean endsAtMidnight() {
        return end.equals(LocalTime.MAX);
    }

    public boolean crossesMidnight() {
        return end.isBefore(start);
    }

    /** Start as minute of the day. */
    public int startMinute() {
        return start.getHour() * 60 + start.getMinute();
    }

    /** End as minute of the day, 1440 for 24:00. */
    public int endMinute() {
        return endsAtMidnight() ? 1440 : end.getHour() * 60 + end.getMinute();
    }
}
