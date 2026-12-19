package dev.inkboard.spi.web;

import jakarta.json.JsonObjectBuilder;
import java.time.Instant;

/** Writes nullable members of JSON answers: {@code null} becomes JSON {@code null}, never a missing member. */
public final class JsonOut {

    private JsonOut() {
    }

    public static JsonObjectBuilder put(JsonObjectBuilder json, String key, String value) {
        return value == null ? json.addNull(key) : json.add(key, value);
    }

    /** ISO-8601 text ({@link Instant#toString()}) or {@code null}. */
    public static JsonObjectBuilder put(JsonObjectBuilder json, String key, Instant value) {
        return value == null ? json.addNull(key) : json.add(key, value.toString());
    }

    public static JsonObjectBuilder put(JsonObjectBuilder json, String key, Double value) {
        return value == null ? json.addNull(key) : json.add(key, value);
    }
}
