package dev.inkboard.calendar.caldav;

import dev.inkboard.calendar.model.CalendarPayload;
import dev.inkboard.calendar.model.FeedProblem;
import dev.inkboard.calendar.model.PayloadDocument;
import dev.inkboard.spi.net.UrlRedaction;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Answer of one {@code calendar-query}.
 *
 * @param collection the collection URI that was queried
 * @param resources  resources with calendar data
 * @param skipped    {@code response} elements without usable calendar data (status 404, missing
 *                   {@code calendar-data}, ...), reported but not fatal
 * @param fetchedAt  when the answer arrived
 */
public record CalDavResult(URI collection, List<CalDavResource> resources, List<FeedProblem> skipped,
        Instant fetchedAt) {

    public CalDavResult {
        Objects.requireNonNull(collection, "collection");
        Objects.requireNonNull(fetchedAt, "fetchedAt");
        resources = List.copyOf(resources);
        skipped = List.copyOf(skipped);
    }

    /** Payload for the expander / the cache: one document per resource. CalDAV has no feed-level ETag here. */
    public CalendarPayload toPayload(String calendarId) {
        return new CalendarPayload(calendarId,
                resources.stream()
                        .map(r -> new PayloadDocument(r.href().toString(), r.etag(), r.calendarData()))
                        .toList(),
                "", fetchedAt);
    }

    /** Counts and a redacted collection URL; full hrefs and bodies stay data. */
    @Override
    public String toString() {
        return "CalDavResult[collection=" + UrlRedaction.redact(collection) + ", resources=" + resources.size()
                + ", skipped=" + skipped.size() + ", fetchedAt=" + fetchedAt + "]";
    }
}
