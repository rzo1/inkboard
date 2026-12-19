package dev.inkboard.calendar.ics;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** Normalization of subscription URLs as users paste them. */
public final class SubscriptionUrls {

    private SubscriptionUrls() {
    }

    /**
     * Parses a user-entered URL: trims it and maps {@code webcal://} and {@code webcals://} to
     * {@code https://} (calendar apps use webcal only as a "subscribe" marker; Inkboard always prefers
     * TLS). Other schemes are returned unchanged; the SSRF guard rejects them later.
     *
     * @throws IllegalArgumentException if the text is not a URI
     */
    public static URI parse(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("URL is empty");
        }
        String trimmed = url.strip();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("webcals://")) {
            trimmed = "https://" + trimmed.substring("webcals://".length());
        } else if (lower.startsWith("webcal://")) {
            trimmed = "https://" + trimmed.substring("webcal://".length());
        }
        try {
            return new URI(trimmed);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Not a valid URL: " + e.getReason(), e);
        }
    }

    /** {@link #parse(String)} for an already parsed URI (maps webcal schemes). */
    public static URI normalize(URI uri) {
        return parse(uri.toString());
    }
}
