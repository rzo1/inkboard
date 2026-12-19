package dev.inkboard.calendar.agenda;

import dev.inkboard.calendar.model.CalendarEvent;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.Objects;

/**
 * An event as shown on one day. A multi-day event yields one entry per day it covers.
 *
 * @param event                the event
 * @param day                  the day this entry is listed under
 * @param start                start in the display zone (all-day: start of the first day)
 * @param end                  exclusive end in the display zone
 * @param continuesFromBefore  the event started before {@code day}
 * @param continuesAfter       the event goes on after {@code day}
 */
public record AgendaEntry(
        CalendarEvent event,
        LocalDate day,
        ZonedDateTime start,
        ZonedDateTime end,
        boolean continuesFromBefore,
        boolean continuesAfter) {

    public AgendaEntry {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(day, "day");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
    }

    public boolean allDay() {
        return event.allDay();
    }
}
