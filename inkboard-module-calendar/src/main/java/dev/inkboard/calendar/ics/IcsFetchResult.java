package dev.inkboard.calendar.ics;

import dev.inkboard.calendar.model.CalendarPayload;
import dev.inkboard.spi.net.UrlRedaction;
import dev.inkboard.calendar.model.PayloadDocument;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Outcome of a conditional GET of an ICS feed. */
public sealed interface IcsFetchResult permits IcsFetchResult.Modified, IcsFetchResult.NotModified {

    URI url();

    /** ETag to send next time, empty if the server sent none. */
    String etag();

    /** Last-Modified to send next time (If-Modified-Since), empty if none. */
    String lastModified();

    Instant fetchedAt();

    /** HTTP 200 with a new iCalendar body. */
    record Modified(URI url, String body, String etag, String lastModified, Instant fetchedAt)
            implements IcsFetchResult {

        public Modified {
            Objects.requireNonNull(url, "url");
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(fetchedAt, "fetchedAt");
            etag = etag == null ? "" : etag;
            lastModified = lastModified == null ? "" : lastModified;
        }

        /** Payload for the expander / the cache. */
        public CalendarPayload toPayload(String calendarId) {
            return new CalendarPayload(calendarId, List.of(new PayloadDocument(url.toString(), etag, body)), etag,
                    fetchedAt);
        }

        /** URL redacted, body as its length only. */
        @Override
        public String toString() {
            return "Modified[url=" + UrlRedaction.redact(url) + ", body=" + body.length() + " chars, etag=" + etag
                    + ", lastModified=" + lastModified + ", fetchedAt=" + fetchedAt + "]";
        }
    }

    /** HTTP 304: the cached payload is still current. */
    record NotModified(URI url, String etag, String lastModified, Instant fetchedAt) implements IcsFetchResult {

        public NotModified {
            Objects.requireNonNull(url, "url");
            Objects.requireNonNull(fetchedAt, "fetchedAt");
            etag = etag == null ? "" : etag;
            lastModified = lastModified == null ? "" : lastModified;
        }

        /** URL redacted. */
        @Override
        public String toString() {
            return "NotModified[url=" + UrlRedaction.redact(url) + ", etag=" + etag + ", lastModified=" + lastModified
                    + ", fetchedAt=" + fetchedAt + "]";
        }
    }
}
