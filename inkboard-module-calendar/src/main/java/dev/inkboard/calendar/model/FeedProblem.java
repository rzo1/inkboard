package dev.inkboard.calendar.model;

import dev.inkboard.spi.net.UrlRedaction;

/**
 * Something in a feed that was skipped or interpreted leniently. Problems never stop the rest of the
 * feed from being used; they are kept for the status page.
 *
 * @param source  href (CalDAV resource) or URL the problem came from, may be empty
 * @param uid     UID of the affected component, empty if unknown
 * @param message human readable, English, no secrets
 */
public record FeedProblem(String source, String uid, String message) {

    public FeedProblem {
        source = source == null ? "" : source;
        uid = uid == null ? "" : uid;
        message = message == null ? "" : message;
    }

    /** Source redacted: private feed URLs carry their secret in path or query (data keeps it). */
    @Override
    public String toString() {
        return "FeedProblem[source=" + UrlRedaction.redact(source) + ", uid=" + uid + ", message=" + message + "]";
    }
}
