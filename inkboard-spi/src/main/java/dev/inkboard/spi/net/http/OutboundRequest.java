package dev.inkboard.spi.net.http;

import dev.inkboard.spi.net.UrlRedaction;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * One outbound HTTP request for {@link OutboundHttpClient}: method, URL, headers, optional body and the limits of
 * this call (one deadline over the whole fetch, body size cap, redirects). Immutable; every {@code with}-style
 * method returns a copy.
 *
 * <p><b>Secrets.</b> Header values never appear in {@link #toString()} or in any exception message. Headers set
 * with {@link #secretHeader} or {@link #basicAuth} are additionally dropped when a redirect leaves the origin
 * (scheme, host, port), so credentials never reach another host or a plain-http downgrade.
 *
 * <p><b>Redirects.</b> {@link #maxRedirects(int)} {@code n >= 0} follows up to {@code n} redirects (each target
 * checked by the SSRF guard again) and fails with {@link OutboundHttpException.Kind#REDIRECT} beyond that;
 * {@link #RETURN_REDIRECTS} follows none and returns the 3xx response to the caller.
 */
public final class OutboundRequest {

    /** {@link #maxRedirects(int)} value: do not follow, return the 3xx response unchanged. */
    public static final int RETURN_REDIRECTS = -1;
    /** Upper bound and default of followed redirects. */
    public static final int MAX_REDIRECTS = 5;
    /** Default deadline of the whole fetch (all hops, each with its body, the guard's DNS lookups included). */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
    /** Default size cap of a 2xx body (after gzip decoding). */
    public static final long DEFAULT_MAX_BODY_BYTES = 4L * 1024 * 1024;

    private final String method;
    private final URI uri;
    private final Map<String, String> headers;
    private final Set<String> secretHeaders;
    private final byte[] body;
    private final Duration timeout;
    private final Long deadlineNanos;
    private final long maxBodyBytes;
    private final int maxRedirects;

    private OutboundRequest(String method, URI uri, Map<String, String> headers, Set<String> secretHeaders,
            byte[] body, Duration timeout, Long deadlineNanos, long maxBodyBytes, int maxRedirects) {
        this.method = Objects.requireNonNull(method, "method").toUpperCase(Locale.ROOT);
        this.uri = Objects.requireNonNull(uri, "uri");
        this.headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        this.secretHeaders = Collections.unmodifiableSet(new TreeSet<>(secretHeaders));
        this.body = body;
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        this.deadlineNanos = deadlineNanos;
        if (maxBodyBytes <= 0) {
            throw new IllegalArgumentException("maxBodyBytes must be positive");
        }
        this.maxBodyBytes = maxBodyBytes;
        if (maxRedirects < RETURN_REDIRECTS || maxRedirects > MAX_REDIRECTS) {
            throw new IllegalArgumentException("maxRedirects must be between " + RETURN_REDIRECTS + " and "
                    + MAX_REDIRECTS);
        }
        this.maxRedirects = maxRedirects;
    }

    /** A request with the given method and body ({@code null} for none) and the default limits. */
    public static OutboundRequest of(String method, URI uri, byte[] body) {
        return new OutboundRequest(method, uri, Map.of(), Set.of(), body == null ? null : body.clone(),
                DEFAULT_TIMEOUT, null, DEFAULT_MAX_BODY_BYTES, MAX_REDIRECTS);
    }

    public static OutboundRequest get(URI uri) {
        return of("GET", uri, null);
    }

    private OutboundRequest copy(String newMethod, URI newUri, Map<String, String> newHeaders, Set<String> newSecrets,
            byte[] newBody, Duration newTimeout, Long newDeadline, long newMax, int newRedirects) {
        return new OutboundRequest(newMethod, newUri, newHeaders, newSecrets, newBody, newTimeout, newDeadline,
                newMax, newRedirects);
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private Map<String, String> headersWithout(String name) {
        Map<String, String> copy = new LinkedHashMap<>();
        headers.forEach((k, v) -> {
            if (!key(k).equals(key(name))) {
                copy.put(k, v);
            }
        });
        return copy;
    }

    /** Sets a header (replacing one of the same name, case-insensitive). A {@code null} value removes it. */
    public OutboundRequest header(String name, String value) {
        Objects.requireNonNull(name, "name");
        Map<String, String> copy = headersWithout(name);
        Set<String> secrets = new TreeSet<>(secretHeaders);
        if (value == null) {
            secrets.remove(key(name));
        } else {
            copy.put(name, value);
        }
        return copy(method, uri, copy, secrets, body, timeout, deadlineNanos, maxBodyBytes, maxRedirects);
    }

    /** Sets a header that carries a credential (API key, token): dropped when a redirect leaves the origin. */
    public OutboundRequest secretHeader(String name, String value) {
        OutboundRequest withHeader = header(name, value);
        if (value == null) {
            return withHeader;
        }
        Set<String> secrets = new TreeSet<>(withHeader.secretHeaders);
        secrets.add(key(name));
        return copy(method, uri, withHeader.headers, secrets, body, timeout, deadlineNanos, maxBodyBytes,
                maxRedirects);
    }

    /** HTTP Basic authentication (RFC 7617, UTF-8) as a secret {@code Authorization} header. */
    public OutboundRequest basicAuth(String username, String password) {
        Objects.requireNonNull(username, "username");
        Objects.requireNonNull(password, "password");
        if (username.indexOf(':') >= 0) {
            throw new IllegalArgumentException("A Basic auth user name must not contain ':'");
        }
        String pair = username + ":" + password;
        return secretHeader("Authorization",
                "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.UTF_8)));
    }

    /** Conditional GET: {@code If-None-Match} with the ETag of the cached copy; blank or {@code null} sends none. */
    public OutboundRequest ifNoneMatch(String etag) {
        return etag == null || etag.isBlank() ? header("If-None-Match", null) : header("If-None-Match", etag.strip());
    }

    /** Conditional GET: {@code If-Modified-Since} with the cached {@code Last-Modified}, sent verbatim. */
    public OutboundRequest ifModifiedSince(String lastModified) {
        return lastModified == null || lastModified.isBlank() ? header("If-Modified-Since", null)
                : header("If-Modified-Since", lastModified.strip());
    }

    public OutboundRequest withoutHeader(String name) {
        return header(name, null);
    }

    /** Deadline of the whole fetch, counted from the start of {@link OutboundHttpClient#execute}. */
    public OutboundRequest timeout(Duration newTimeout) {
        return copy(method, uri, headers, secretHeaders, body, newTimeout, deadlineNanos, maxBodyBytes, maxRedirects);
    }

    /**
     * An absolute deadline ({@link System#nanoTime()} based) on top of {@link #timeout}: the earlier of both wins
     * (a caller with a budget for several requests).
     */
    public OutboundRequest deadline(long nanoTime) {
        return copy(method, uri, headers, secretHeaders, body, timeout, nanoTime, maxBodyBytes, maxRedirects);
    }

    /** Size cap of a 2xx body; a larger body fails with {@link OutboundHttpException.Kind#TOO_LARGE}. */
    public OutboundRequest maxBodyBytes(long bytes) {
        return copy(method, uri, headers, secretHeaders, body, timeout, deadlineNanos, bytes, maxRedirects);
    }

    /** {@code 0..}{@value #MAX_REDIRECTS} redirects followed, or {@link #RETURN_REDIRECTS}. */
    public OutboundRequest maxRedirects(int redirects) {
        return copy(method, uri, headers, secretHeaders, body, timeout, deadlineNanos, maxBodyBytes, redirects);
    }

    /** Same request to another URL (a redirect hop). */
    public OutboundRequest withUri(URI newUri) {
        return copy(method, newUri, headers, secretHeaders, body, timeout, deadlineNanos, maxBodyBytes, maxRedirects);
    }

    /** Same request with another method and body ({@code null} for none). */
    public OutboundRequest withMethod(String newMethod, byte[] newBody) {
        return copy(newMethod, uri, headers, secretHeaders, newBody == null ? null : newBody.clone(), timeout,
                deadlineNanos, maxBodyBytes, maxRedirects);
    }

    /** Copy without the secret headers (a redirect to another origin). */
    OutboundRequest withoutSecrets() {
        Map<String, String> copy = new LinkedHashMap<>();
        headers.forEach((k, v) -> {
            if (!secretHeaders.contains(key(k))) {
                copy.put(k, v);
            }
        });
        return copy(method, uri, copy, Set.of(), body, timeout, deadlineNanos, maxBodyBytes, maxRedirects);
    }

    public String method() {
        return method;
    }

    public URI uri() {
        return uri;
    }

    /** Header names as given, in insertion order. */
    public Map<String, String> headers() {
        return headers;
    }

    /** Lower-case names of the secret headers. */
    public Set<String> secretHeaders() {
        return secretHeaders;
    }

    /** Header value by case-insensitive name, or {@code null}. */
    public String header(String name) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (key(e.getKey()).equals(key(name))) {
                return e.getValue();
            }
        }
        return null;
    }

    /** The request body (a copy), or {@code null}. */
    public byte[] body() {
        return body == null ? null : body.clone();
    }

    boolean hasBody() {
        return body != null;
    }

    byte[] bodyUnsafe() {
        return body;
    }

    public Duration timeout() {
        return timeout;
    }

    /** The absolute deadline set with {@link #deadline(long)}, or {@code null}. */
    public Long deadlineNanos() {
        return deadlineNanos;
    }

    public long maxBodyBytes() {
        return maxBodyBytes;
    }

    public int maxRedirects() {
        return maxRedirects;
    }

    /** Method and redacted URL ({@link UrlRedaction}): what messages and logs may show. */
    public String target() {
        return method + " " + UrlRedaction.redact(uri);
    }

    /** Never shows header values (credentials) nor path and query of the URL (private feed tokens). */
    @Override
    public String toString() {
        return "OutboundRequest[" + target() + ", headers=" + headers.keySet() + ", timeout=" + timeout.toMillis()
                + " ms, maxBodyBytes=" + maxBodyBytes + ", maxRedirects=" + maxRedirects + "]";
    }
}
