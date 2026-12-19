package dev.inkboard.calendar.model;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;

/**
 * One concrete, expanded event (a single event or one occurrence of a series).
 *
 * <p>{@code start} and {@code end} are in the zone of the {@link ExpansionWindow} that produced the
 * event; {@code end} is exclusive. All-day events start at the beginning of their first day and end
 * at the beginning of the day after their last day (iCalendar {@code DTEND;VALUE=DATE} semantics);
 * for them only the dates are meaningful, see {@link #startDate()} and {@link #endDate()}.
 *
 * @param calendarId which subscription the event belongs to
 * @param uid        iCalendar UID (generated if the source has none)
 * @param title      SUMMARY, unescaped, single line, possibly empty
 * @param location   LOCATION, unescaped, single line, possibly empty
 */
public record CalendarEvent(
        String calendarId,
        String uid,
        String title,
        String location,
        ZonedDateTime start,
        ZonedDateTime end,
        boolean allDay,
        RecurrenceInfo recurrence) {

    public CalendarEvent {
        Objects.requireNonNull(calendarId, "calendarId");
        Objects.requireNonNull(uid, "uid");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        title = title == null ? "" : title;
        location = location == null ? "" : location;
        recurrence = recurrence == null ? RecurrenceInfo.SINGLE : recurrence;
        if (end.isBefore(start)) {
            throw new IllegalArgumentException("end before start: " + start + " / " + end);
        }
    }

    /** First day of the event (for timed events: in the event's own zone). */
    public LocalDate startDate() {
        return start.toLocalDate();
    }

    /** Exclusive end date of an all-day event; for timed events the date of {@link #end}. */
    public LocalDate endDate() {
        return end.toLocalDate();
    }

    /** Unique key of this occurrence inside its calendar: UID plus recurrence id. */
    public String occurrenceKey() {
        return recurrence.recurrenceId().isEmpty() ? uid : uid + "/" + recurrence.recurrenceId();
    }

    /** First day on which the event is visible in {@code zone}. */
    public LocalDate firstDay(ZoneId zone) {
        return allDay ? startDate() : start.withZoneSameInstant(zone).toLocalDate();
    }

    /** Last day (inclusive) on which the event is visible in {@code zone}. */
    public LocalDate lastDay(ZoneId zone) {
        if (allDay) {
            LocalDate last = endDate().minusDays(1);
            return last.isBefore(startDate()) ? startDate() : last;
        }
        ZonedDateTime localStart = start.withZoneSameInstant(zone);
        ZonedDateTime localEnd = end.withZoneSameInstant(zone);
        if (!localEnd.isAfter(localStart)) {
            return localStart.toLocalDate();
        }
        // end is exclusive: an event ending at midnight does not show on the next day
        return localEnd.minusNanos(1).toLocalDate();
    }

    /** Whether the event is visible on {@code day} in {@code zone}. */
    public boolean occursOn(LocalDate day, ZoneId zone) {
        return !day.isBefore(firstDay(zone)) && !day.isAfter(lastDay(zone));
    }
}
