package dev.inkboard.waste.subscription;

import dev.inkboard.spi.net.UrlRedaction;
import dev.inkboard.waste.http.Credentials;
import java.net.URI;
import java.time.Duration;

/**
 * A waste calendar subscription with its secrets decrypted (server side only; the API never returns the password).
 *
 * @param fetchRevision incremented on every change of URL or credentials
 */
public record Subscription(long id, String name, URI url, String username, String password, boolean enabled,
        int refreshHours, int fetchRevision) {

    /** Source id on the status page and for the stale marker. */
    public static String sourceId(long id) {
        return "waste.sub-" + id;
    }

    public String sourceId() {
        return sourceId(id);
    }

    /** Basic auth, or {@code null} without a user name. */
    public Credentials credentials() {
        return username == null || username.isBlank() ? null
                : new Credentials(username, password == null ? "" : password);
    }

    /** How old the data may get before it is stale: two refresh intervals plus an hour of slack. */
    public static Duration maxDataAge(int refreshHours) {
        return Duration.ofHours(2L * refreshHours + 1);
    }

    /** Neither the password nor path and query of the URL. */
    @Override
    public String toString() {
        return "Subscription[id=" + id + ", name=" + name + ", url=" + UrlRedaction.redact(url) + ", username="
                + username + ", password=" + (password == null ? "none" : "***") + ", enabled=" + enabled
                + ", refreshHours=" + refreshHours + ", fetchRevision=" + fetchRevision + "]";
    }
}
