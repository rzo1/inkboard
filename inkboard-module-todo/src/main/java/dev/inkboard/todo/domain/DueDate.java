package dev.inkboard.todo.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Due date of a todo: a calendar date, optionally with a wall-clock time (minute precision). Stored as
 * local values; they are interpreted in the target's zone when the due state is computed, so "due
 * Friday" stays Friday wherever the server runs.
 *
 * @param date the day
 * @param time time of day, or {@code null} for an all-day due date
 */
public record DueDate(LocalDate date, LocalTime time) {

    public DueDate {
        Objects.requireNonNull(date, "date");
        time = time == null ? null : time.truncatedTo(ChronoUnit.MINUTES);
    }

    public static DueDate on(LocalDate date) {
        return new DueDate(date, null);
    }

    public static DueDate at(LocalDate date, LocalTime time) {
        return new DueDate(date, Objects.requireNonNull(time, "time"));
    }

    public boolean isAllDay() {
        return time == null;
    }

    /**
     * The moment from which the todo is overdue. All-day: the start of the next day in the zone (so
     * it is overdue only after its day has ended, also on 23- and 25-hour DST days). With a time:
     * that wall-clock time; a time inside the spring-forward gap moves forward by the gap length
     * (02:30 → 03:30), an ambiguous time in the fall-back overlap uses the earlier offset (the first
     * 02:30).
     */
    public Instant deadline(ZoneId zone) {
        if (time == null) {
            return date.plusDays(1).atStartOfDay(zone).toInstant();
        }
        return date.atTime(time).atZone(zone).toInstant();
    }
}
