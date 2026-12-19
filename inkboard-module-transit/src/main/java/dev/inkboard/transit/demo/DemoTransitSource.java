package dev.inkboard.transit.demo;

import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.commute.Commute;
import dev.inkboard.transit.commute.CommuteBoard;
import dev.inkboard.transit.commute.CommuteView;
import dev.inkboard.transit.commute.CommuteWindows;
import dev.inkboard.transit.config.CommuteRecord;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.runtime.TransitSource;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * A fixed {@link TransitSource} for the gallery and widget tests: commutes plus one cache state per stop. The board
 * is computed exactly like in production ({@link CommuteWindows}, {@link CommuteBoard}), only the cache is a map.
 *
 * @param snapshots stop id to the cache state; the age is recomputed for the render clock
 */
public record DemoTransitSource(List<CommuteRecord> commutes, Map<String, DepartureSnapshot> snapshots,
        Attribution attribution) implements TransitSource {

    public DemoTransitSource {
        commutes = List.copyOf(commutes);
        snapshots = Map.copyOf(snapshots);
    }

    @Override
    public CommuteView view(CommuteRecord record, ZoneId zone, Instant now) {
        Commute commute = record.toCommute();
        if (!CommuteWindows.shouldFetch(commute, now, zone)) {
            return new CommuteView.Inactive(commute, CommuteWindows.nextWindowStart(commute, now, zone));
        }
        DepartureSnapshot stored = snapshots.getOrDefault(record.stopId(), DepartureSnapshot.loadingSnapshot());
        DepartureSnapshot snapshot = stored.fetchedAt() == null ? stored : new DepartureSnapshot(stored.departures(),
                stored.fetchedAt(), Duration.between(stored.fetchedAt(), now), stored.stale(), stored.error(),
                stored.refreshing());
        return new CommuteView.Board(commute, CommuteWindows.isActive(commute, now, zone),
                CommuteBoard.rows(commute, snapshot.departures(), now, false), snapshot, attribution);
    }
}
