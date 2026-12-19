package dev.inkboard.calendar.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Days [{@code firstDay}, {@code endDay}) in {@code zone} for which recurrences are expanded.
 * Floating times (no TZID, no {@code Z}) are interpreted in {@code zone}.
 */
public record ExpansionWindow(LocalDate firstDay, LocalDate endDay, ZoneId zone) {

    public ExpansionWindow {
        Objects.requireNonNull(firstDay, "firstDay");
        Objects.requireNonNull(endDay, "endDay");
        Objects.requireNonNull(zone, "zone");
        if (!endDay.isAfter(firstDay)) {
            throw new IllegalArgumentException("endDay must be after firstDay");
        }
    }

    /** {@code days} days starting with {@code firstDay}. */
    public static ExpansionWindow days(LocalDate firstDay, int days, ZoneId zone) {
        return new ExpansionWindow(firstDay, firstDay.plusDays(days), zone);
    }

    /** Start of {@link #firstDay} in {@link #zone}. */
    public Instant from() {
        return firstDay.atStartOfDay(zone).toInstant();
    }

    /** Start of {@link #endDay} in {@link #zone} (exclusive). */
    public Instant to() {
        return endDay.atStartOfDay(zone).toInstant();
    }
}
