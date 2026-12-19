package dev.inkboard.waste.http;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Optional;

/** Parsing and checking of feed URLs as users paste them. */
public final class FeedUrls {

    public static final int MAX_LENGTH = 2048;

    private FeedUrls() {
    }

    /**
     * Trims, maps {@code webcal://} / {@code webcals://} to {@code https://} (calendar apps use webcal only as a
     * "subscribe" marker) and checks the result: absolute http(s) URL with a host, no user name or password in it
     * (credentials go into their own fields), at most {@value #MAX_LENGTH} characters.
     *
     * @return the URL, or empty with {@code problem} filled
     */
    public static Optional<URI> parse(String text, StringBuilder problem) {
        if (text == null || text.isBlank()) {
            problem.append("must not be empty");
            return Optional.empty();
        }
        String trimmed = text.strip();
        if (trimmed.length() > MAX_LENGTH) {
            problem.append("must have at most " + MAX_LENGTH + " characters");
            return Optional.empty();
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("webcals://")) {
            trimmed = "https://" + trimmed.substring("webcals://".length());
        } else if (lower.startsWith("webcal://")) {
            trimmed = "https://" + trimmed.substring("webcal://".length());
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            problem.append("is not a valid URL");
            return Optional.empty();
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!uri.isAbsolute() || uri.isOpaque() || !(scheme.equals("http") || scheme.equals("https"))) {
            problem.append("must be an http or https URL");
            return Optional.empty();
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            problem.append("has no valid host name");
            return Optional.empty();
        }
        if (uri.getRawUserInfo() != null) {
            problem.append("must not contain a user name or password; use the credential fields");
            return Optional.empty();
        }
        return Optional.of(uri);
    }

    /** Same scheme, host and port: a stored password may only be sent there. */
    public static boolean sameOrigin(URI a, URI b) {
        if (a == null || b == null) {
            return false;
        }
        return String.valueOf(a.getScheme()).equalsIgnoreCase(String.valueOf(b.getScheme()))
                && String.valueOf(a.getHost()).equalsIgnoreCase(String.valueOf(b.getHost()))
                && port(a) == port(b);
    }

    private static int port(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }
}
