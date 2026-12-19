package dev.inkboard.transit.commute;

import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.model.Attribution;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

/** What the departures widget gets for one commute. */
public sealed interface CommuteView {

    Commute commute();

    /** Outside windows and lead time: nothing was fetched. {@code nextWindowStart} feeds "nächste: Mo 06:30". */
    record Inactive(Commute commute, Optional<ZonedDateTime> nextWindowStart) implements CommuteView {
    }

    /**
     * Inside a window ({@code active}) or its lead time ({@code active == false}).
     *
     * @param rows        board rows (filtered, sorted, limited)
     * @param snapshot    cache state: stale marker, age, error
     * @param attribution attribution of the provider, {@code null} if the provider is unknown
     */
    record Board(Commute commute, boolean active, List<CommuteBoard.Row> rows, DepartureSnapshot snapshot,
                 Attribution attribution) implements CommuteView {

        public Board {
            rows = List.copyOf(rows);
        }
    }
}
