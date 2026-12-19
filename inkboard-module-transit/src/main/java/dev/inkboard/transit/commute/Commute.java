package dev.inkboard.transit.commute;

import dev.inkboard.transit.model.DepartureFilter;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * A configured commute: who travels, from which stop with which provider, which departures matter, and when the
 * board is shown.
 *
 * @param id             stable id (DB key later)
 * @param name           display name, e.g. "Arbeit Heilbronn"
 * @param personIds      ids of the persons this commute belongs to (person ids from M2; strings for now);
 *                       empty = shared / household
 * @param providerId     id of the configured provider instance, e.g. {@code efa-bw}
 * @param stopId         provider stop id, e.g. {@code de:08125:1438}
 * @param filter         direction (destination substring or stop ids), lines, products, platforms
 * @param walkingMinutes walking time from home to the stop, 0..180
 * @param maxRows        number of departures on the board, 1..20
 * @param windows        display windows; empty = never shown, never fetched
 * @param leadTime       how long before a window the data is already fetched (and the Kindle wakes up),
 *                       0..12 h
 */
public record Commute(
        String id,
        String name,
        List<String> personIds,
        String providerId,
        String stopId,
        DepartureFilter filter,
        int walkingMinutes,
        int maxRows,
        List<DisplayWindow> windows,
        Duration leadTime) {

    public static final Duration MAX_LEAD_TIME = Duration.ofHours(12);

    public Commute {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        personIds = personIds == null ? List.of() : List.copyOf(personIds);
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(stopId, "stopId");
        filter = filter == null ? DepartureFilter.NONE : filter;
        if (walkingMinutes < 0 || walkingMinutes > 180) {
            throw new IllegalArgumentException("walkingMinutes must be 0..180");
        }
        if (maxRows < 1 || maxRows > 20) {
            throw new IllegalArgumentException("maxRows must be 1..20");
        }
        windows = windows == null ? List.of() : List.copyOf(windows);
        leadTime = leadTime == null ? Duration.ZERO : leadTime;
        if (leadTime.isNegative() || leadTime.compareTo(MAX_LEAD_TIME) > 0) {
            throw new IllegalArgumentException("leadTime must be 0..12h");
        }
    }
}
