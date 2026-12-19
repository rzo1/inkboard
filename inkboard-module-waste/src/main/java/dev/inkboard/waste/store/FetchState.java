package dev.inkboard.waste.store;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Fetch state of one subscription.
 *
 * @param lastSuccess   last fetch that answered 200 or 304
 * @param dataFetchedAt when the stored document was fetched ({@code null}: no data yet)
 * @param windowFrom    first day of the stored pickups
 * @param windowTo      last day of the stored pickups
 * @param windowZone    zone id the timed pickups were assigned to days in
 */
public record FetchState(String etag, String lastModified, Instant lastAttempt, Instant lastSuccess,
        Instant lastFailure, String lastError, String lastErrorCode, int consecutiveFailures, Instant dataFetchedAt,
        LocalDate windowFrom, LocalDate windowTo, String windowZone, int eventCount, int pickupCount, int problemCount, List<String> problems) {

    /** Never fetched or tried. */
    public static final FetchState NONE = new FetchState(null, null, null, null, null, null, null, 0, null, null, null, null, 0, 0, 0,
            List.of());

    public FetchState {
        problems = List.copyOf(problems);
    }

    /** Pickups of a successful fetch are stored. */
    public boolean hasData() {
        return dataFetchedAt != null;
    }

    /** The latest attempt failed (a success resets the failure count). */
    public boolean failing() {
        return consecutiveFailures > 0;
    }

    /** Time of the shown data for the stale marker: the last confirmation, else the fetch of the document. */
    public Instant dataTime() {
        return lastSuccess != null ? lastSuccess : dataFetchedAt;
    }
}
