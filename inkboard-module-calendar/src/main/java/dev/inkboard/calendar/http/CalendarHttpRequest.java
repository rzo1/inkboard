package dev.inkboard.calendar.http;

import dev.inkboard.spi.net.UrlRedaction;
import java.net.URI;
import java.util.Map;
import java.util.Objects;

/**
 * One outgoing HTTP request of the calendar module.
 *
 * @param method  {@code GET}, {@code REPORT}, ...
 * @param uri     absolute target
 * @param headers header names are case-insensitive; stored as given
 * @param body    request body (UTF-8) or {@code null}
 */
public record CalendarHttpRequest(String method, URI uri, Map<String, String> headers, String body) {

    public CalendarHttpRequest {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(uri, "uri");
        headers = Map.copyOf(headers == null ? Map.of() : headers);
    }

    public static CalendarHttpRequest get(URI uri, Map<String, String> headers) {
        return new CalendarHttpRequest("GET", uri, headers, null);
    }

    /** Header value by case-insensitive name, or {@code null}. */
    public String header(String name) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    @Override
    public String toString() {
        // never print header values: Authorization would leak
        return "CalendarHttpRequest[" + method + " " + UrlRedaction.redact(uri) + ", headers=" + headers.keySet() + "]";
    }
}
