package dev.inkboard.core.target;

import java.time.LocalTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Night quiet hours of a target: the device does not wake up in this daily span (battery), unless a module's refresh
 * window (e.g. a commute) asks for it. Local wall time of the target, every day; start inclusive, end exclusive;
 * {@code end <= start} runs overnight ({@code 23:00-05:00}). At most {@value #MAX_MINUTES} minutes long, so the device
 * keeps at least four hours of normal refreshes per day. Pure logic.
 *
 * @param startMinute minute of the day the quiet hours begin, 0..1439
 * @param endMinute   minute of the day they end (the first minute with refreshes again), 0..1439, not {@code start}
 */
public record QuietHours(int startMinute, int endMinute) {

    public static final int MINUTES_PER_DAY = 24 * 60;
    /** 20 hours. */
    public static final int MAX_MINUTES = 20 * 60;

    private static final Pattern TIME = Pattern.compile("([01][0-9]|2[0-3]):([0-5][0-9])");

    public QuietHours {
        if (startMinute < 0 || startMinute >= MINUTES_PER_DAY || endMinute < 0 || endMinute >= MINUTES_PER_DAY) {
            throw new IllegalArgumentException("quiet hours: times must be 00:00..23:59");
        }
        if (startMinute == endMinute) {
            throw new IllegalArgumentException("quiet hours: start and end must differ");
        }
        if (Math.floorMod(endMinute - startMinute, MINUTES_PER_DAY) > MAX_MINUTES) {
            throw new IllegalArgumentException("quiet hours: at most 20 hours");
        }
    }

    /** {@code "HH:MM"} to minutes, or -1 if malformed. */
    public static int parseTime(String text) {
        if (text == null) {
            return -1;
        }
        Matcher matcher = TIME.matcher(text.strip());
        if (!matcher.matches()) {
            return -1;
        }
        return Integer.parseInt(matcher.group(1)) * 60 + Integer.parseInt(matcher.group(2));
    }

    public static String format(int minute) {
        return "%02d:%02d".formatted(minute / 60, minute % 60);
    }

    /** True if this minute of the day lies inside the quiet hours. */
    public boolean contains(int minuteOfDay) {
        int m = Math.floorMod(minuteOfDay, MINUTES_PER_DAY);
        return startMinute < endMinute ? m >= startMinute && m < endMinute : m >= startMinute || m < endMinute;
    }

    public boolean contains(LocalTime time) {
        return contains(time.getHour() * 60 + time.getMinute());
    }

    /** Length in minutes. */
    public int minutes() {
        return Math.floorMod(endMinute - startMinute, MINUTES_PER_DAY);
    }

    public String start() {
        return format(startMinute);
    }

    public String end() {
        return format(endMinute);
    }

    @Override
    public String toString() {
        return start() + "-" + end();
    }
}
