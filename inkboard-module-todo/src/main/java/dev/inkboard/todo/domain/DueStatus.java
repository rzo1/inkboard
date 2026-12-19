package dev.inkboard.todo.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

/** Due state of a todo at a moment in a zone. */
public enum DueStatus {
    /** No due date. */
    NONE,
    /** The deadline has passed ({@link DueDate#deadline}). */
    OVERDUE,
    /** Due today and the deadline has not passed yet. */
    DUE_TODAY,
    /** Due within the next {@code upcomingDays} days (tomorrow at the earliest). */
    UPCOMING,
    /** Due later than that. */
    LATER;

    public static final int DEFAULT_UPCOMING_DAYS = 7;

    /**
     * @param due          the due date or {@code null}
     * @param now          the current moment
     * @param zone         the target's zone ("today" is the local date of {@code now} there)
     * @param upcomingDays days after today that count as upcoming ({@code 0}: nothing is upcoming)
     */
    public static DueStatus of(DueDate due, Instant now, ZoneId zone, int upcomingDays) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(zone, "zone");
        if (upcomingDays < 0) {
            throw new IllegalArgumentException("upcomingDays must not be negative");
        }
        if (due == null) {
            return NONE;
        }
        if (!now.isBefore(due.deadline(zone))) {
            return OVERDUE;
        }
        LocalDate today = LocalDate.ofInstant(now, zone);
        if (!due.date().isAfter(today)) {
            return DUE_TODAY;
        }
        return due.date().isAfter(today.plusDays(upcomingDays)) ? LATER : UPCOMING;
    }

    public static DueStatus of(DueDate due, Instant now, ZoneId zone) {
        return of(due, now, zone, DEFAULT_UPCOMING_DAYS);
    }
}
