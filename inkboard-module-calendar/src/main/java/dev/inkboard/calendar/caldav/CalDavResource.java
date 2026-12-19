package dev.inkboard.calendar.caldav;

import dev.inkboard.spi.net.UrlRedaction;
import java.net.URI;
import java.util.Objects;

/**
 * One calendar object resource from a {@code calendar-query} answer.
 *
 * @param href         absolute URI of the resource (relative hrefs are resolved against the request URI)
 * @param etag         {@code getetag} as sent (quotes included), empty if the server did not send one
 * @param calendarData the iCalendar text ({@code calendar-data})
 */
public record CalDavResource(URI href, String etag, String calendarData) {

    public CalDavResource {
        Objects.requireNonNull(href, "href");
        etag = etag == null ? "" : etag;
        Objects.requireNonNull(calendarData, "calendarData");
    }

    /** Href redacted, body as its length only. */
    @Override
    public String toString() {
        return "CalDavResource[href=" + UrlRedaction.redact(href) + ", etag=" + etag + ", calendarData="
                + calendarData.length() + " chars]";
    }
}
