package dev.inkboard.spi.net.http;

import dev.inkboard.spi.net.UrlRedaction;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * One HTTP response of {@link OutboundHttpClient}. Any status is a normal response; only transport problems throw.
 *
 * @param status       HTTP status code
 * @param uri          the URL that produced this response (after redirects: the last hop)
 * @param headers      header names in lower case
 * @param body         body bytes (gzip already decoded). For a 2xx status the complete body within the size cap; for
 *                     any other status a short body drained for diagnostics (at most
 *                     {@link JdkOutboundTransport#ERROR_BODY_BYTES}), or empty if it was longer or did not finish in
 *                     time
 * @param bodyComplete {@code false} if a non-2xx body was dropped instead of read to its end
 */
public record OutboundResponse(int status, URI uri, Map<String, List<String>> headers, byte[] body,
        boolean bodyComplete) {

    public OutboundResponse {
        Objects.requireNonNull(uri, "uri");
        Map<String, List<String>> lower = new TreeMap<>();
        if (headers != null) {
            headers.forEach((k, v) -> lower.merge(k.toLowerCase(Locale.ROOT), List.copyOf(v), (a, b) -> {
                List<String> merged = new ArrayList<>(a);
                merged.addAll(b);
                return List.copyOf(merged);
            }));
        }
        headers = Map.copyOf(lower);
        body = body == null ? new byte[0] : body;
    }

    /** A complete response (test doubles, fakes). */
    public OutboundResponse(int status, URI uri, Map<String, List<String>> headers, byte[] body) {
        this(status, uri, headers, body, true);
    }

    /** First value of a header (case-insensitive), or {@code null}. */
    public String header(String name) {
        List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    public String contentType() {
        return header("content-type");
    }

    /** {@code ETag} for the next conditional request, or {@code null}. */
    public String etag() {
        return header("etag");
    }

    /** {@code Last-Modified} for the next conditional request ({@code If-Modified-Since}), or {@code null}. */
    public String lastModified() {
        return header("last-modified");
    }

    public boolean isSuccess() {
        return status >= 200 && status < 300;
    }

    public boolean isRedirect() {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    public boolean isNotModified() {
        return status == 304;
    }

    /** URL redacted, body as its length only. */
    @Override
    public String toString() {
        return "OutboundResponse[" + status + " " + UrlRedaction.redact(uri) + ", " + body.length + " bytes"
                + (bodyComplete ? "" : " (body dropped)") + "]";
    }
}
