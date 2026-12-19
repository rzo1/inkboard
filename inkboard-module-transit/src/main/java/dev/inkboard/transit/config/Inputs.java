package dev.inkboard.transit.config;

import jakarta.json.JsonArray;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Lenient readers for admin API JSON that collect {@code "<field>: <problem>"} instead of failing at the first. */
final class Inputs {

    private Inputs() {
    }

    /** String member or {@code null}; a wrong type is a problem. */
    static String string(JsonObject json, String key, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonString text) {
            return text.getString();
        }
        problems.add(key + ": must be a string");
        return null;
    }

    /** Whole number or {@code fallback}; out of range or wrong type is a problem. */
    static int integer(JsonObject json, String key, int fallback, int min, int max, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return fallback;
        }
        if (value instanceof JsonNumber number && number.isIntegral()) {
            long parsed = number.longValue();
            if (parsed >= min && parsed <= max && number.bigDecimalValue().scale() <= 0) {
                return (int) parsed;
            }
        }
        problems.add(key + ": must be a whole number from " + min + " to " + max);
        return fallback;
    }

    static boolean bool(JsonObject json, String key, boolean fallback, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return fallback;
        }
        if (value == JsonValue.TRUE || value == JsonValue.FALSE) {
            return value == JsonValue.TRUE;
        }
        problems.add(key + ": must be true or false");
        return fallback;
    }

    /** Array of strings (blank entries dropped) or {@code null} if absent. */
    static List<String> strings(JsonObject json, String key, int maxItems, int maxLength, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (!(value instanceof JsonArray array)) {
            problems.add(key + ": must be a list of texts");
            return null;
        }
        List<String> result = new ArrayList<>();
        for (JsonValue element : array) {
            if (!(element instanceof JsonString text)) {
                problems.add(key + ": must be a list of texts");
                return null;
            }
            String stripped = text.getString().strip();
            if (stripped.isEmpty()) {
                continue;
            }
            if (stripped.length() > maxLength || controls(stripped)) {
                problems.add(key + ": entries must have at most " + maxLength + " characters, no line breaks");
                return null;
            }
            if (!result.contains(stripped)) {
                result.add(stripped);
            }
        }
        if (result.size() > maxItems) {
            problems.add(key + ": at most " + maxItems + " entries");
            return null;
        }
        return result;
    }

    /** A required, single-line text of at most {@code max} characters. */
    static Optional<String> text(String value, int max, String key, List<String> problems) {
        if (value == null || value.isBlank()) {
            problems.add(key + ": is required");
            return Optional.empty();
        }
        String stripped = value.strip();
        if (stripped.length() > max) {
            problems.add(key + ": must have at most " + max + " characters");
            return Optional.empty();
        }
        if (controls(stripped)) {
            problems.add(key + ": must not contain line breaks or control characters");
            return Optional.empty();
        }
        return Optional.of(stripped);
    }

    static boolean controls(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                return true;
            }
        }
        return false;
    }

    /** Absolute http(s) URL with host, without user info, query or fragment; trailing slashes removed. */
    static Optional<URI> baseUrl(String value, String key, List<String> problems) {
        if (value == null || value.isBlank()) {
            problems.add(key + ": is required");
            return Optional.empty();
        }
        String stripped = value.strip();
        while (stripped.endsWith("/")) {
            stripped = stripped.substring(0, stripped.length() - 1);
        }
        if (stripped.length() > 500) {
            problems.add(key + ": must have at most 500 characters");
            return Optional.empty();
        }
        try {
            URI uri = new URI(stripped);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!uri.isAbsolute() || !(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) {
                problems.add(key + ": must be an http or https URL with a host");
                return Optional.empty();
            }
            if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                problems.add(key + ": must not contain a user name, query or fragment");
                return Optional.empty();
            }
            return Optional.of(uri);
        } catch (URISyntaxException e) {
            problems.add(key + ": is not a valid URL");
            return Optional.empty();
        }
    }
}
