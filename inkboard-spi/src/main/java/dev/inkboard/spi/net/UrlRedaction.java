package dev.inkboard.spi.net;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * Shortens URLs for messages, logs and problem reports. Private feed URLs carry their secret in the
 * path or query (Google "private-...", Outlook/iCloud publish links, {@code ?token=}), so only
 * scheme, host and port are kept: {@code https://calendar.google.com/…}.
 */
public final class UrlRedaction {

    private UrlRedaction() {
    }

    /** Same for a URL kept as text (hrefs in problems and payloads); empty stays empty. */
    public static String redact(String url) {
        if (url == null || url.isEmpty()) {
            return "";
        }
        try {
            return redact(new URI(url.strip()));
        } catch (URISyntaxException e) {
            return "(invalid URL)";
        }
    }

    public static String redact(URI uri) {
        if (uri == null) {
            return "(no URL)";
        }
        if (uri.getHost() == null) {
            return uri.getScheme() == null ? "(relative URL)" : uri.getScheme() + ":…";
        }
        StringBuilder out = new StringBuilder();
        if (uri.getScheme() != null) {
            out.append(uri.getScheme()).append("://");
        }
        out.append(uri.getHost());
        if (uri.getPort() >= 0) {
            out.append(':').append(uri.getPort());
        }
        String path = uri.getRawPath();
        boolean hasMore = (path != null && !path.isEmpty() && !path.equals("/"))
                || uri.getRawQuery() != null || uri.getRawFragment() != null;
        out.append(hasMore ? "/…" : "/");
        return out.toString();
    }
}
