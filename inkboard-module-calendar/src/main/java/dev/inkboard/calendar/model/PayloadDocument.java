package dev.inkboard.calendar.model;

import dev.inkboard.spi.net.UrlRedaction;
import java.util.Objects;

/**
 * One iCalendar document as fetched: the whole feed for an ICS subscription, one resource for CalDAV.
 *
 * @param source href or URL
 * @param etag   ETag as sent by the server (quotes included), empty if none
 * @param ics    the iCalendar text
 */
public record PayloadDocument(String source, String etag, String ics) {

    public PayloadDocument {
        source = source == null ? "" : source;
        etag = etag == null ? "" : etag;
        Objects.requireNonNull(ics, "ics");
    }

    /** Source redacted, body as its length only. */
    @Override
    public String toString() {
        return "PayloadDocument[source=" + UrlRedaction.redact(source) + ", etag=" + etag + ", ics=" + ics.length()
                + " chars]";
    }
}
