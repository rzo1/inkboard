package dev.inkboard.transit.cache;

import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.provider.TransitProviderException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * What the cache hands to a widget. Never throws; failures are data.
 *
 * <ul>
 *   <li>fresh: data, {@code error == null}, {@code stale == false}</li>
 *   <li>stale: the last fetch failed, {@code departures} are from the last good fetch ({@code age} old) and
 *       {@code error} says why: show the data with a stale marker</li>
 *   <li>failed: no usable data ({@code departures} empty, {@code fetchedAt == null}) and {@code error}
 *       set: show an error box</li>
 *   <li>loading: no data and no error yet, the first fetch is running: show "lädt …"</li>
 * </ul>
 * {@code refreshing} is orthogonal: an update is running in the background; the next render gets its result.
 *
 * @param departures all departures of the stop from the last good fetch (unfiltered)
 * @param fetchedAt  time of the last good fetch, {@code null} if there is none (or it was too old to use)
 * @param age        {@code now - fetchedAt}, {@code null} if {@code fetchedAt} is {@code null}
 * @param stale      true if the data is older than the last fetch attempt (that attempt failed)
 * @param error      error of the last attempt, {@code null} if it succeeded
 * @param refreshing an update is running right now
 */
public record DepartureSnapshot(List<Departure> departures, Instant fetchedAt, Duration age, boolean stale,
                                TransitProviderException error, boolean refreshing) {

    public DepartureSnapshot {
        departures = departures == null ? List.of() : List.copyOf(departures);
    }

    /** Not refreshing. */
    public DepartureSnapshot(List<Departure> departures, Instant fetchedAt, Duration age, boolean stale,
                             TransitProviderException error) {
        this(departures, fetchedAt, age, stale, error, false);
    }

    public boolean hasData() {
        return fetchedAt != null;
    }

    /** No usable data and an error: render an error box. */
    public boolean failed() {
        return fetchedAt == null && error != null;
    }

    /** No data and no error yet: the first fetch is still running. */
    public boolean loading() {
        return fetchedAt == null && error == null;
    }

    public DepartureSnapshot withRefreshing(boolean value) {
        return value == refreshing ? this : new DepartureSnapshot(departures, fetchedAt, age, stale, error, value);
    }

    public static DepartureSnapshot error(TransitProviderException error) {
        return new DepartureSnapshot(List.of(), null, null, false, error);
    }

    /** Cold cache: nothing known yet, the first fetch was started. */
    public static DepartureSnapshot loadingSnapshot() {
        return new DepartureSnapshot(List.of(), null, null, false, null, true);
    }
}
