package dev.inkboard.calendar.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Raw result of one fetch of a subscription, before expansion. This is what the M2 integration
 * stores so that the cache can be re-expanded for a new window without fetching again.
 *
 * @param calendarId subscription id
 * @param documents  iCalendar documents (one for ICS, one per resource for CalDAV)
 * @param etag       ETag of the feed for the next conditional GET (ICS), empty if none / not applicable
 * @param fetchedAt  when the data was fetched
 */
public record CalendarPayload(String calendarId, List<PayloadDocument> documents, String etag, Instant fetchedAt) {

    public CalendarPayload {
        Objects.requireNonNull(calendarId, "calendarId");
        Objects.requireNonNull(fetchedAt, "fetchedAt");
        documents = List.copyOf(documents == null ? List.of() : documents);
        etag = etag == null ? "" : etag;
    }

    /** Documents redacted (see {@link PayloadDocument#toString()}). */
    @Override
    public String toString() {
        return "CalendarPayload[calendarId=" + calendarId + ", documents=" + documents + ", etag=" + etag
                + ", fetchedAt=" + fetchedAt + "]";
    }
}
