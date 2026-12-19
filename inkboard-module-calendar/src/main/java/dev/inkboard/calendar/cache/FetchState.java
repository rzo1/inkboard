package dev.inkboard.calendar.cache;

import dev.inkboard.calendar.model.ExpansionWindow;
import java.time.Instant;
import java.util.List;

/**
 * What is known about the last fetches of a subscription ({@code calendar_fetch_state}).
 *
 * @param etag            validator for the next conditional GET, or {@code null}
 * @param lastModified    validator for the next conditional GET, or {@code null}
 * @param lastAttempt     last fetch attempt, or {@code null}
 * @param lastSuccess     last successful fetch (200 or 304), or {@code null}: the age of the shown data
 * @param lastFailure     last failed attempt, or {@code null}
 * @param lastError       message of the last failure (no secrets), or {@code null}
 * @param lastErrorCode   stable code of the last failure ({@code CalendarFetchException.Failure} name or
 *                        {@code BUSY}/{@code INTERNAL}), or {@code null}
 * @param window          window of the stored events, or {@code null} if nothing was expanded yet
 * @param dataFetchedAt   when the stored documents were fetched, or {@code null} if there are none
 * @param problems        the first feed problems of the last expansion (messages only)
 */
public record FetchState(String etag, String lastModified, Instant lastAttempt, Instant lastSuccess,
        Instant lastFailure, String lastError, String lastErrorCode, int consecutiveFailures, ExpansionWindow window,
        Instant dataFetchedAt, int eventCount, int problemCount, List<String> problems) {

    public static final FetchState NONE =
            new FetchState(null, null, null, null, null, null, null, 0, null, null, 0, 0, List.of());

    public FetchState {
        problems = List.copyOf(problems == null ? List.of() : problems);
    }

    /** True if the last attempt failed (a later success clears it). */
    public boolean failing() {
        return lastFailure != null && (lastSuccess == null || lastFailure.isAfter(lastSuccess));
    }

    public boolean hasData() {
        return dataFetchedAt != null;
    }
}
