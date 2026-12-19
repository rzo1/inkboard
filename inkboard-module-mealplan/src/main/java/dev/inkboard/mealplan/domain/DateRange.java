package dev.inkboard.mealplan.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

/** An inclusive range of calendar days. */
public record DateRange(LocalDate start, LocalDate end) {

    public DateRange {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (end.isBefore(start)) {
            throw new IllegalArgumentException("end " + end + " before start " + start);
        }
    }

    /** All days from start to end, inclusive. */
    public List<LocalDate> days() {
        return start.datesUntil(end.plusDays(1)).toList();
    }

    public int length() {
        return days().size();
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(start) && !date.isAfter(end);
    }

    /** Start of the first day in the zone (handles days that do not start at 00:00 because of DST). */
    public Instant startInstant(ZoneId zone) {
        return start.atStartOfDay(zone).toInstant();
    }

    /** Start of the day after the last day in the zone, exclusive end. */
    public Instant endInstantExclusive(ZoneId zone) {
        return end.plusDays(1).atStartOfDay(zone).toInstant();
    }

    /** Real elapsed time of the range in the zone, e.g. 167 h for the week in which DST starts. */
    public Duration duration(ZoneId zone) {
        return Duration.between(startInstant(zone), endInstantExclusive(zone));
    }
}
