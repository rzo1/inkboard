package dev.inkboard.calendar.http;

import dev.inkboard.spi.net.UrlRedaction;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * One HTTP response with the body already decoded to text.
 *
 * @param status  HTTP status code
 * @param uri     URI that produced this response (after redirects: the last one)
 * @param headers header names in lower case
 * @param body    decoded body, never {@code null}
 */
public record CalendarHttpResponse(int status, URI uri, Map<String, List<String>> headers, String body) {

    public CalendarHttpResponse {
        Objects.requireNonNull(uri, "uri");
        Map<String, List<String>> lower = new TreeMap<>();
        if (headers != null) {
            headers.forEach((k, v) -> lower.merge(k.toLowerCase(Locale.ROOT), List.copyOf(v), (a, b) -> {
                var merged = new java.util.ArrayList<>(a);
                merged.addAll(b);
                return List.copyOf(merged);
            }));
        }
        headers = Map.copyOf(lower);
        body = body == null ? "" : body;
    }

    /** First value of a header (case-insensitive), or {@code null}. */
    public String header(String name) {
        List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    public boolean isRedirect() {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    @Override
    public String toString() {
        return "CalendarHttpResponse[" + status + " " + UrlRedaction.redact(uri) + ", " + body.length() + " chars]";
    }
}
