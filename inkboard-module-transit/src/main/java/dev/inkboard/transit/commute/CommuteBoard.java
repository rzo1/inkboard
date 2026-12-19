package dev.inkboard.transit.commute;

import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.Departures;

import java.time.Instant;
import java.util.List;

/** Builds the rows of a commute's departure board from a (cached, unfiltered) departure list. */
public final class CommuteBoard {

    /** One board row. */
    public record Row(Departure departure, LeaveInfo leave) {
    }

    private CommuteBoard() {
    }

    /**
     * Applies the commute's filter, sorts by best known time and keeps {@code commute.maxRows()} rows.
     * Departed rows are dropped. Cancelled departures are kept and marked ({@link LeaveInfo.Status#CANCELLED}).
     * Missed ones (can no longer be reached on foot) are dropped unless {@code showMissed}.
     */
    public static List<Row> rows(Commute commute, List<Departure> departures, Instant now, boolean showMissed) {
        return departures.stream()
                .filter(commute.filter()::matches)
                .sorted(Departures.BY_EFFECTIVE_TIME)
                .map(d -> new Row(d, LeaveInfo.compute(d, commute.walkingMinutes(), now)))
                .filter(r -> r.leave().status() != LeaveInfo.Status.DEPARTED)
                .filter(r -> showMissed || r.leave().status() != LeaveInfo.Status.MISSED)
                .limit(commute.maxRows())
                .toList();
    }
}
