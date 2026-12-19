package dev.inkboard.core.kindle;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A time window of a playlist entry (binding rule P2 of the orchestrator, same semantics as the
 * editor's {@code playlist-model.js}). Pure logic.
 *
 * <p>Evaluated in the target's local <em>wall time</em>: an instant is converted to the local date
 * and time of the target's zone, and only that is compared. That gives the DST rules directly:
 * <ul>
 *   <li>a boundary inside a skipped hour (spring forward) takes effect at the first valid instant
 *       after the gap, because the first local time that exists afterwards is already past it;</li>
 *   <li>during the repeated hour (fall back) both occurrences have the same wall time, so a window
 *       covering it is active in both.</li>
 * </ul>
 *
 * @param startMinute minute of the day the window starts (inclusive), 0..1439
 * @param endMinute   minute of the day it ends (exclusive), 1..1440 (1440 = {@code 24:00});
 *                    {@code end < start} is an overnight window, {@code end == start} is invalid
 * @param days        the local days the window <em>starts</em> on, at least one
 * @param refreshMinutes how often the device should fetch while the window is active and its page is eligible
 *                    ({@value #MIN_REFRESH}..{@value #MAX_REFRESH} minutes), or {@code null}: the target's normal
 *                    schedule
 */
public record PageWindow(int startMinute, int endMinute, Set<DayOfWeek> days, Integer refreshMinutes) {

    public static final int END_OF_DAY = 24 * 60;
    public static final int MIN_REFRESH = 1;
    public static final int MAX_REFRESH = 30;

    /** A window without its own refresh interval. */
    public PageWindow(int startMinute, int endMinute, Set<DayOfWeek> days) {
        this(startMinute, endMinute, days, null);
    }

    public PageWindow {
        if (startMinute < 0 || startMinute >= END_OF_DAY) {
            throw new IllegalArgumentException("start must be 00:00..23:59");
        }
        if (endMinute < 1 || endMinute > END_OF_DAY) {
            throw new IllegalArgumentException("end must be 00:01..24:00");
        }
        if (endMinute == startMinute) {
            throw new IllegalArgumentException("start and end must differ");
        }
        if (days == null || days.isEmpty()) {
            throw new IllegalArgumentException("at least one day");
        }
        days = Set.copyOf(days);
        if (refreshMinutes != null && (refreshMinutes < MIN_REFRESH || refreshMinutes > MAX_REFRESH)) {
            throw new IllegalArgumentException("refresh interval must be " + MIN_REFRESH + ".." + MAX_REFRESH
                    + " minutes");
        }
    }

    /** {@code HH:mm} or {@code 24:00} (end only) to minutes; throws for anything else. */
    public static int parseTime(String text, boolean end) {
        if (end && "24:00".equals(text)) {
            return END_OF_DAY;
        }
        if (text == null || !text.matches("\\d{2}:\\d{2}")) {
            throw new IllegalArgumentException("time must be HH:mm");
        }
        try {
            LocalTime time = LocalTime.parse(text);
            return time.getHour() * 60 + time.getMinute();
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("time must be HH:mm", e);
        }
    }

    /** Whether the window is active at this local wall time of the target. */
    public boolean activeAt(LocalDateTime local) {
        // the window can only have started today or (overnight, or ending at 24:00) yesterday
        return activeFrom(local, local.toLocalDate().atStartOfDay())
                || activeFrom(local, local.toLocalDate().minusDays(1).atStartOfDay());
    }

    private boolean activeFrom(LocalDateTime local, LocalDateTime startDay) {
        if (!days.contains(startDay.getDayOfWeek())) {
            return false;
        }
        LocalDateTime start = startDay.plusMinutes(startMinute);
        LocalDateTime end = endMinute > startMinute
                ? startDay.plusMinutes(endMinute)
                : startDay.plusDays(1).plusMinutes(endMinute);
        return !local.isBefore(start) && local.isBefore(end);
    }

    /** {@code MON,TUE,...} in week order. */
    public static String formatDays(Set<DayOfWeek> days) {
        return days.stream().sorted().map(day -> day.name().substring(0, 3)).collect(Collectors.joining(","));
    }

    public static Set<DayOfWeek> parseDays(String text) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (String part : text.split(",")) {
            String code = part.strip().toUpperCase(Locale.ROOT);
            DayOfWeek day = null;
            for (DayOfWeek candidate : DayOfWeek.values()) {
                if (candidate.name().startsWith(code) && code.length() == 3) {
                    day = candidate;
                }
            }
            if (day == null) {
                throw new IllegalArgumentException("unknown day " + part);
            }
            days.add(day);
        }
        return days;
    }
}
