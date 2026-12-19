package dev.inkboard.core.web;

import dev.inkboard.core.config.BootstrapConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Which reverse proxies may tell Inkboard the original scheme and client address.
 *
 * <p>Inkboard normally runs over plain HTTP on the LAN ({@code http://truenas:8080}). Behind an
 * HTTPS reverse proxy, the proxy reports the original scheme in {@code X-Forwarded-Proto} and the
 * client in {@code X-Forwarded-For}. Those headers are only believed when the direct peer's address
 * is listed in the setting {@value #PROPERTY} (environment variable {@code INKBOARD_TRUSTED_PROXIES}):
 * a comma-separated list of exact IP addresses. Default: empty, no proxy is trusted, so any client
 * could otherwise forge the headers.
 */
@ApplicationScoped
public class TrustedProxies {

    public static final String PROPERTY = "inkboard.trusted.proxies";

    private static final Logger LOG = LogManager.getLogger(TrustedProxies.class);
    private static final Pattern ADDRESS = Pattern.compile("[0-9A-Fa-f.:]{2,45}");

    private final Set<String> trusted;

    public TrustedProxies() {
        this(BootstrapConfig.value(PROPERTY).orElse(""));
    }

    public TrustedProxies(String setting) {
        this.trusted = parse(setting);
        if (!trusted.isEmpty()) {
            LOG.info("Trusting X-Forwarded-Proto/X-Forwarded-For from {}", trusted);
        }
    }

    /** Exact addresses; invalid entries are ignored with a warning. */
    static Set<String> parse(String setting) {
        if (setting == null || setting.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(setting.split(","))
                .map(String::strip)
                .filter(entry -> !entry.isEmpty())
                .filter(entry -> {
                    boolean valid = ADDRESS.matcher(entry).matches();
                    if (!valid) {
                        LOG.warn("Ignoring invalid entry in {}: only IP addresses are allowed", PROPERTY);
                    }
                    return valid;
                })
                .map(entry -> entry.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean isTrusted(String peer) {
        return peer != null && trusted.contains(peer.toLowerCase(Locale.ROOT));
    }

    /** True if the browser talks HTTPS to us, directly or through a trusted proxy. */
    public boolean secure(HttpServletRequest request) {
        return secure(request.getScheme(), request.getRemoteAddr(), request.getHeader("X-Forwarded-Proto"));
    }

    public boolean secure(String scheme, String peer, String forwardedProto) {
        if ("https".equalsIgnoreCase(scheme)) {
            return true;
        }
        if (forwardedProto == null || !isTrusted(peer)) {
            return false;
        }
        // a proxy chain may append values; the first one is what the browser used
        String first = forwardedProto.split(",", 2)[0].strip();
        return "https".equalsIgnoreCase(first);
    }

    /** The client address: the peer, or the last address a trusted proxy added to X-Forwarded-For. */
    public String client(HttpServletRequest request) {
        return client(request.getRemoteAddr(), request.getHeader("X-Forwarded-For"));
    }

    public String client(String peer, String forwardedFor) {
        if (forwardedFor != null && isTrusted(peer)) {
            String[] hops = forwardedFor.split(",");
            String last = hops[hops.length - 1].strip();
            if (ADDRESS.matcher(last).matches()) {
                return last;
            }
        }
        return peer == null || peer.isBlank() ? "unknown" : peer;
    }
}
