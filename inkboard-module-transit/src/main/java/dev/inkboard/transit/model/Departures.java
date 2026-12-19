package dev.inkboard.transit.model;

import java.util.Comparator;
import java.util.List;

/** Sorting and selection of departure lists. */
public final class Departures {

    /** Best known time, then planned time, then label, then destination: a total, stable order. */
    public static final Comparator<Departure> BY_EFFECTIVE_TIME = Comparator
            .comparing(Departure::effectiveTime)
            .thenComparing(Departure::plannedTime)
            .thenComparing(Departure::label)
            .thenComparing(d -> d.destination() == null ? "" : d.destination());

    private Departures() {
    }

    /** Filters, sorts by {@link #BY_EFFECTIVE_TIME} and keeps the first {@code limit}; cancelled ones are kept. */
    public static List<Departure> select(List<Departure> departures, DepartureFilter filter, int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        DepartureFilter f = filter == null ? DepartureFilter.NONE : filter;
        return departures.stream().filter(f::matches).sorted(BY_EFFECTIVE_TIME).limit(limit).toList();
    }
}
