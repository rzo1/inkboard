package dev.inkboard.spi.schedule;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * A period of the week in which a target should refresh more often than its normal refresh hint,
 * contributed by a module (for example the transit module: a commute's display window plus its lead
 * time, every 3 minutes) or by the playlist (a page window with its own refresh interval). Times are the
 * target's local <em>wall time</em>, with the semantics of the playlist windows: start inclusive, end
 * exclusive, {@code endMinute = 1440} is {@code 24:00}, {@code endMinute <= startMinute} is an overnight
 * window whose {@code days} are the days it starts on.
 *
 * <p>Optionally the window is limited to a range of local <em>dates</em> ({@code firstDate}..{@code lastDate},
 * inclusive, either may be open): it is active only at wall times whose own date lies in the range (an
 * overnight part after midnight therefore needs the following date in the range too). This is the playlist's
 * date range rule, so a page's window and the page's eligibility agree.
 *
 * @param days            the local days the window starts on, at least one
 * @param startMinute     minute of the day it starts, 0..1439
 * @param endMinute       minute of the day it ends (exclusive), 1..1440
 * @param intervalMinutes how often the device should fetch inside the window, 1..60 minutes
 * @param firstDate       first local date the window is active on, or {@code null} (no lower bound)
 * @param lastDate        last local date the window is active on, or {@code null} (no upper bound)
 */
public record RefreshWindow(Set<DayOfWeek> days, int startMinute, int endMinute, int intervalMinutes,
        LocalDate firstDate, LocalDate lastDate) {

    public static final int MINUTES_PER_DAY = 24 * 60;

    public RefreshWindow {
        Objects.requireNonNull(days, "days");
        if (days.isEmpty()) {
            throw new IllegalArgumentException("at least one day");
        }
        days = Set.copyOf(EnumSet.copyOf(days));
        if (startMinute < 0 || startMinute >= MINUTES_PER_DAY) {
            throw new IllegalArgumentException("startMinute must be 0..1439");
        }
        if (endMinute < 1 || endMinute > MINUTES_PER_DAY) {
            throw new IllegalArgumentException("endMinute must be 1..1440");
        }
        if (startMinute == endMinute) {
            throw new IllegalArgumentException("start and end must differ");
        }
        if (intervalMinutes < 1 || intervalMinutes > 60) {
            throw new IllegalArgumentException("intervalMinutes must be 1..60");
        }
        if (firstDate != null && lastDate != null && firstDate.isAfter(lastDate)) {
            throw new IllegalArgumentException("firstDate must not be after lastDate");
        }
    }

    /** A window without a date range (every week). */
    public RefreshWindow(Set<DayOfWeek> days, int startMinute, int endMinute, int intervalMinutes) {
        this(days, startMinute, endMinute, intervalMinutes, null, null);
    }

    /** True if the window runs past midnight into the next day. */
    public boolean overnight() {
        return endMinute < startMinute;
    }

    /** True if the window has a date range (at least one bound). */
    public boolean dated() {
        return firstDate != null || lastDate != null;
    }

    /** True if wall times on this local date may be inside the window (the date range only, not the weekdays). */
    public boolean onDate(LocalDate date) {
        return (firstDate == null || !date.isBefore(firstDate)) && (lastDate == null || !date.isAfter(lastDate));
    }

    /** The same window every week, without the date range. */
    public RefreshWindow weekly() {
        return dated() ? new RefreshWindow(days, startMinute, endMinute, intervalMinutes) : this;
    }
}
