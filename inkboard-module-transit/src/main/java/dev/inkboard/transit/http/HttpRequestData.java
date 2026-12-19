package dev.inkboard.transit.http;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * An outbound HTTP request. Header values may contain credentials: {@link #toString()} never prints them.
 *
 * @param method  {@code GET} or {@code POST}
 * @param uri     absolute http(s) URI
 * @param headers request headers (no {@code Host}, {@code Content-Length}, {@code Connection})
 * @param body    request body, {@code null} for GET
 */
public record HttpRequestData(String method, URI uri, Map<String, String> headers, byte[] body) {

    public HttpRequestData {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(uri, "uri");
        headers = headers == null ? Map.of() : Map.copyOf(headers);
    }

    public static HttpRequestData get(URI uri, Map<String, String> headers) {
        return new HttpRequestData("GET", uri, headers, null);
    }

    public static HttpRequestData postJson(URI uri, Map<String, String> headers, String json) {
        Map<String, String> h = new LinkedHashMap<>(headers == null ? Map.of() : headers);
        h.putIfAbsent("Content-Type", "application/json");
        return new HttpRequestData("POST", uri, h, json.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String toString() {
        return method + " " + uri + " (headers: " + headers.keySet() + ")";
    }
}
