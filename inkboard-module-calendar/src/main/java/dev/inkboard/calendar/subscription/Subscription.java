package dev.inkboard.calendar.subscription;

import dev.inkboard.calendar.http.Credentials;
import dev.inkboard.spi.net.UrlRedaction;
import dev.inkboard.spi.person.PersonRef;
import java.net.URI;
import java.util.Objects;

/**
 * A subscription with its secrets decrypted, as the fetcher needs it. {@link #toString()} shows
 * neither the URL's path nor the password.
 *
 * @param username      Basic auth user, or {@code null}
 * @param password      Basic auth password, or {@code null}
 * @param color         {@code #rrggbb} of the source calendar, or {@code null}
 * @param grayTone      explicit gray tone 0..15, or {@code null} (derived, see {@link #effectiveTone()})
 * @param fetchRevision changes with kind, URL or credentials; a refresh stores its result only if the
 *                      revision is unchanged
 */
public record Subscription(long id, String name, SubscriptionKind kind, URI url, String username, String password,
        PersonRef owner, String color, Integer grayTone, boolean enabled, int refreshMinutes, int fetchRevision) {

    /** Tone of a subscription without color and explicit tone. */
    public static final int DEFAULT_TONE = 5;
    /** Lightest derived tone: lighter bars vanish on white. */
    public static final int MAX_DERIVED_TONE = 11;

    public Subscription {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(owner, "owner");
    }

    /** Basic auth credentials, or {@code null} without a user name. */
    public Credentials credentials() {
        if (username == null || username.isEmpty()) {
            return null;
        }
        return new Credentials(username, password == null ? "" : password);
    }

    /** The gray tone of the subscription on the Kindle: explicit, else from the color, else a default. */
    public int effectiveTone() {
        return effectiveTone(grayTone, color);
    }

    /** See {@link #effectiveTone()}. */
    public static int effectiveTone(Integer grayTone, String color) {
        if (grayTone != null) {
            return grayTone;
        }
        if (color != null && color.matches("#[0-9a-fA-F]{6}")) {
            int rgb = Integer.parseInt(color.substring(1), 16);
            int r = (rgb >> 16) & 0xff;
            int g = (rgb >> 8) & 0xff;
            int b = rgb & 0xff;
            // relative luminance on the sRGB values (good enough to keep the order of light and dark)
            double luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b;
            return Math.min(MAX_DERIVED_TONE, (int) Math.round(luminance / 255.0 * 15));
        }
        return DEFAULT_TONE;
    }

    /** Same scheme, host (case-insensitive) and effective port. */
    public static boolean sameOrigin(URI a, URI b) {
        if (a == null || b == null || a.getScheme() == null || b.getScheme() == null || a.getHost() == null
                || b.getHost() == null) {
            return false;
        }
        return a.getScheme().equalsIgnoreCase(b.getScheme()) && a.getHost().equalsIgnoreCase(b.getHost())
                && port(a) == port(b);
    }

    private static int port(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    /** Source id on the status page: {@code calendar.sub-<id>}. */
    public String sourceId() {
        return sourceId(id);
    }

    public static String sourceId(long id) {
        return "calendar.sub-" + id;
    }

    @Override
    public String toString() {
        return "Subscription[id=" + id + ", name=" + name + ", kind=" + kind.wireName() + ", url="
                + UrlRedaction.redact(url) + ", username=" + username + ", password=" + (password == null ? "none" : "***")
                + ", owner=" + owner + ", enabled=" + enabled + ", refreshMinutes=" + refreshMinutes + "]";
    }
}
