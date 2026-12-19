package dev.inkboard.calendar.ical;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;

/** A DATE or DATE-TIME value after time zone resolution. */
sealed interface ICalTime permits ICalTime.DateValue, ICalTime.DateTimeValue {

    /** {@code VALUE=DATE}: an all-day value without time zone. */
    record DateValue(LocalDate date) implements ICalTime {

        public DateValue {
            Objects.requireNonNull(date, "date");
        }
    }

    /**
     * A wall time in a zone. UTC values ({@code ...Z}) use {@link ResolvedZone#UTC}; floating values use
     * the expansion zone and are marked {@code floating}.
     */
    record DateTimeValue(LocalDateTime local, ResolvedZone zone, boolean floating) implements ICalTime {

        public DateTimeValue {
            Objects.requireNonNull(local, "local");
            Objects.requireNonNull(zone, "zone");
        }

        public Instant instant() {
            return zone.toInstant(local);
        }
    }
}
