package dev.inkboard.calendar.model;

import java.util.Objects;

/**
 * Where an expanded event comes from.
 *
 * @param kind         single event, generated occurrence of a series, or an overridden occurrence
 * @param recurrenceId original start of the occurrence ({@code RECURRENCE-ID}) in a normalized form:
 *                     ISO date ({@code 2026-10-26}) for all-day series, UTC instant
 *                     ({@code 2026-10-26T08:00:00Z}) otherwise; empty for {@link Kind#SINGLE}
 */
public record RecurrenceInfo(Kind kind, String recurrenceId) {

    public enum Kind {
        /** Not part of a recurring series. */
        SINGLE,
        /** Generated from RRULE/RDATE of the series. */
        OCCURRENCE,
        /** A series occurrence replaced by its own component (same UID with RECURRENCE-ID). */
        OVERRIDE
    }

    public static final RecurrenceInfo SINGLE = new RecurrenceInfo(Kind.SINGLE, "");

    public RecurrenceInfo {
        Objects.requireNonNull(kind, "kind");
        recurrenceId = recurrenceId == null ? "" : recurrenceId;
    }

    public boolean isRecurring() {
        return kind != Kind.SINGLE;
    }
}
