package dev.inkboard.spi.web;

import jakarta.json.Json;
import jakarta.json.JsonException;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Defensive reading of JSON request bodies for module REST resources (take the body as
 * {@code byte[]}): syntax errors and wrong member types become a 400 {@link ApiError} instead of a
 * container error page. The core's request guard already limits the body size. Used by the core and the modules.
 */
public final class JsonRequests {

    /** Largest accepted body (the request guard allows 1 MiB with a session). */
    public static final int MAX_BYTES = 1024 * 1024;

    private JsonRequests() {
    }

    /** The body as a JSON object, at most {@link #MAX_BYTES}. */
    public static JsonObject object(byte[] body) {
        return object(body, MAX_BYTES);
    }

    /**
     * The body as a JSON object of at most {@code maxBytes} (413 {@code too_large} beyond). The body must be
     * valid UTF-8: malformed bytes are a 400, never silently replaced by U+FFFD.
     */
    public static JsonObject object(byte[] body, int maxBytes) {
        if (body == null || body.length == 0) {
            throw ApiError.badJson("A JSON object is required as request body");
        }
        if (body.length > maxBytes) {
            throw new ApiError(413, "too_large", "The request body is larger than " + maxBytes + " bytes");
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body)).toString();
        } catch (CharacterCodingException e) {
            throw ApiError.badJson("The request body is not valid UTF-8");
        }
        try (JsonReader reader = Json.createReader(new StringReader(text))) {
            JsonValue value = reader.readValue();
            if (!(value instanceof JsonObject object)) {
                throw ApiError.badJson("A JSON object is required as request body");
            }
            return object;
        } catch (JsonException | IllegalStateException | ArithmeticException | StackOverflowError e) {
            throw ApiError.badJson("The request body is not valid JSON");
        }
    }

    /** A string member; {@code null} if absent or JSON null. */
    public static String string(JsonObject json, String key) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonString string) {
            return string.getString();
        }
        throw ApiError.invalid(key + ": must be a string");
    }

    /** A whole-number member; {@code null} if absent or JSON null. */
    public static Integer integer(JsonObject json, String key) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonNumber number) {
            try {
                return number.bigDecimalValue().intValueExact();
            } catch (ArithmeticException e) {
                throw ApiError.invalid(key + ": must be a whole number");
            }
        }
        throw ApiError.invalid(key + ": must be a number");
    }

    /** A finite number member; {@code null} if absent or JSON null. */
    public static Double number(JsonObject json, String key) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonNumber number) {
            double result = number.doubleValue();
            if (Double.isFinite(result)) {
                return result;
            }
        }
        throw ApiError.invalid(key + ": must be a number");
    }

    /** A boolean member; {@code null} if absent or JSON null. */
    public static Boolean bool(JsonObject json, String key) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value == JsonValue.TRUE) {
            return Boolean.TRUE;
        }
        if (value == JsonValue.FALSE) {
            return Boolean.FALSE;
        }
        throw ApiError.invalid(key + ": must be true or false");
    }
}
