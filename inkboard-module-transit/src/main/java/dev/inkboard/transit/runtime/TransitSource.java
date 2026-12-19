package dev.inkboard.transit.runtime;

import dev.inkboard.transit.commute.CommuteView;
import dev.inkboard.transit.config.CommuteRecord;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/**
 * What the departures widget reads. Production: {@link TransitRuntime} (database + cache); gallery and tests: fixed
 * demo data. Both methods are render paths: they never wait for the network.
 */
public interface TransitSource {

    /** All commutes (enabled and disabled), by name. */
    List<CommuteRecord> commutes();

    /**
     * The board of a commute at {@code now} in the target's zone: inactive (outside window and lead time, nothing
     * fetched) or the rows from the cache's last known state (stale, failed or loading included).
     */
    CommuteView view(CommuteRecord commute, ZoneId zone, Instant now);
}
