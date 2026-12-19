package dev.inkboard.calendar.ical;

import dev.inkboard.calendar.ical.ICalValues.NominalDuration;
import java.util.List;

/**
 * A VEVENT with its values interpreted, ready for expansion.
 *
 * @param end          DTEND or {@code null}
 * @param duration     DURATION or {@code null}
 * @param rrule        raw RRULE or {@code null}
 * @param recurrenceId RECURRENCE-ID or {@code null}
 * @param thisAndFuture the RECURRENCE-ID has {@code RANGE=THISANDFUTURE}: the change applies to all later occurrences
 * @param order        position in the input, for stable tie-breaking
 */
record VEventData(
        String source,
        String uid,
        String title,
        String location,
        boolean cancelled,
        ICalTime start,
        ICalTime end,
        NominalDuration duration,
        String rrule,
        List<ICalValues.RDate> rdates,
        List<ICalTime> exdates,
        ICalTime recurrenceId,
        boolean thisAndFuture,
        int sequence,
        int order) {

    VEventData {
        rdates = List.copyOf(rdates);
        exdates = List.copyOf(exdates);
    }

    boolean isAllDay() {
        return start instanceof ICalTime.DateValue;
    }

    boolean isRecurring() {
        return rrule != null || !rdates.isEmpty();
    }
}
