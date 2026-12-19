package dev.inkboard.transit.provider;

import jakarta.json.JsonArray;
import jakarta.json.JsonException;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import jakarta.json.spi.JsonProvider;
import jakarta.json.stream.JsonParsingException;

import java.io.StringReader;
import java.util.List;

/**
 * Null-tolerant JSON-P helpers for parsing provider responses. Every accessor returns {@code null} / empty
 * instead of throwing when a field is missing or has an unexpected type, because the providers' response
 * structures are not strictly standardized.
 */
public final class JsonValues {

    /** Deepest accepted nesting of objects and arrays; real provider answers are well under 20 levels. */
    public static final int MAX_DEPTH = 64;

    private static volatile JsonProvider provider;

    private JsonValues() {
    }

    /** The JSON-P provider (Apache Johnzon in TomEE), looked up once. */
    public static JsonProvider provider() {
        JsonProvider p = provider;
        if (p == null) {
            p = JsonProvider.provider();
            provider = p;
        }
        return p;
    }

    /**
     * Parses a JSON object; anything else (array, garbage, HTML error page) is a {@code PARSE} error marked
     * {@linkplain TransitProviderException#providerWide() provider-wide}: such an answer is not about one stop.
     */
    public static JsonObject parseObject(String text) {
        // a UTF-8 byte order mark in front of the JSON (some proxies and error pages send one) is not an error
        String json = text != null && !text.isEmpty() && text.charAt(0) == '﻿' ? text.substring(1) : text;
        if (json == null || json.isBlank()) {
            throw new TransitProviderException(TransitProviderException.Kind.PARSE, "empty response", null, true);
        }
        if (tooDeep(json)) {
            // the JSON-P reader builds the tree recursively: a deep enough answer (2 MB of '[') would end in a
            // StackOverflowError instead of a PARSE error (no backoff, no status entry)
            throw new TransitProviderException(TransitProviderException.Kind.PARSE,
                    "response is nested deeper than " + MAX_DEPTH + " levels", null, true);
        }
        try (JsonReader reader = provider().createReader(new StringReader(json))) {
            JsonValue v = reader.readValue();
            if (v.getValueType() != JsonValue.ValueType.OBJECT) {
                throw new TransitProviderException(TransitProviderException.Kind.PARSE,
                        "expected a JSON object, got " + v.getValueType(), null, true);
            }
            return v.asJsonObject();
        } catch (JsonParsingException e) {
            throw new TransitProviderException(TransitProviderException.Kind.PARSE,
                    "response is not valid JSON: " + e.getMessage(), e, true);
        } catch (JsonException e) {
            throw new TransitProviderException(TransitProviderException.Kind.PARSE,
                    "response could not be read: " + e.getMessage(), e, true);
        }
    }

    /** Whether objects/arrays nest deeper than {@link #MAX_DEPTH} (brackets inside strings do not count). */
    static boolean tooDeep(String json) {
        int depth = 0;
        boolean inString = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++; // the escaped character, whatever it is
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '{' || c == '[') {
                if (++depth > MAX_DEPTH) {
                    return true;
                }
            } else if (c == '}' || c == ']') {
                depth--;
            }
        }
        return false;
    }

    public static JsonObject obj(JsonObject o, String key) {
        if (o == null) {
            return null;
        }
        JsonValue v = o.get(key);
        return v != null && v.getValueType() == JsonValue.ValueType.OBJECT ? v.asJsonObject() : null;
    }

    public static List<JsonObject> objects(JsonObject o, String key) {
        JsonArray a = arr(o, key);
        if (a == null) {
            return List.of();
        }
        return a.stream()
                .filter(v -> v.getValueType() == JsonValue.ValueType.OBJECT)
                .map(JsonValue::asJsonObject)
                .toList();
    }

    public static JsonArray arr(JsonObject o, String key) {
        if (o == null) {
            return null;
        }
        JsonValue v = o.get(key);
        return v != null && v.getValueType() == JsonValue.ValueType.ARRAY ? v.asJsonArray() : null;
    }

    /** String value, numbers converted to their text; blank strings become {@code null}. */
    public static String str(JsonObject o, String key) {
        if (o == null) {
            return null;
        }
        JsonValue v = o.get(key);
        if (v == null) {
            return null;
        }
        String s = switch (v.getValueType()) {
            case STRING -> ((JsonString) v).getString();
            case NUMBER -> ((JsonNumber) v).toString();
            default -> null;
        };
        return s == null || s.isBlank() ? null : s.strip();
    }

    /** Strings of an array; non-string entries are converted like {@link #str}. */
    public static List<String> strings(JsonObject o, String key) {
        JsonArray a = arr(o, key);
        if (a == null) {
            return List.of();
        }
        return a.stream().map(v -> switch (v.getValueType()) {
            case STRING -> ((JsonString) v).getString();
            case NUMBER -> v.toString();
            default -> null;
        }).filter(s -> s != null && !s.isBlank()).toList();
    }

    /**
     * The value of an integral JSON number that fits an {@code int}, else {@code null} (treated as missing): never
     * silently narrowed, so a journey number beyond the int range cannot become another (negative) train number and
     * a message id beyond 2^32 cannot pick up another message.
     */
    public static Integer exactInt(JsonNumber n) {
        if (n == null || !n.isIntegral()) {
            return null;
        }
        try {
            return n.intValueExact();
        } catch (ArithmeticException e) {
            return null;
        }
    }

    /** An integral number (or numeric string) that fits an {@code int}; anything else is {@code null}. */
    public static Integer integer(JsonObject o, String key) {
        if (o == null) {
            return null;
        }
        JsonValue v = o.get(key);
        if (v instanceof JsonNumber n) {
            return exactInt(n);
        }
        if (v instanceof JsonString s) {
            try {
                return Integer.parseInt(s.getString().strip());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    public static Double decimal(JsonValue v) {
        return v instanceof JsonNumber n ? n.doubleValue() : null;
    }

    /** True only for JSON {@code true} (or the string "true"). */
    public static boolean bool(JsonObject o, String key) {
        if (o == null) {
            return false;
        }
        JsonValue v = o.get(key);
        return v == JsonValue.TRUE || v instanceof JsonString s && "true".equalsIgnoreCase(s.getString());
    }
}
