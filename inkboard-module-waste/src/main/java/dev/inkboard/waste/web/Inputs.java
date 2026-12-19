package dev.inkboard.waste.web;

import dev.inkboard.spi.text.TextSanitizer;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.util.List;

/** Reading JSON members of request bodies while collecting {@code "<field>: <problem>"} details. */
public final class Inputs {

    private Inputs() {
    }

    /** A string member; {@code null} if absent or JSON null; a non-string adds a problem. */
    public static String string(JsonObject json, String key, List<String> problems) {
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

    /** A whole number member in {@code [min, max]}; {@code null} if absent or JSON null. */
    public static Integer integer(JsonObject json, String key, int min, int max, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonNumber number) {
            try {
                int result = number.bigDecimalValue().intValueExact();
                if (result >= min && result <= max) {
                    return result;
                }
            } catch (ArithmeticException e) {
                // not a whole number in int range
            }
        }
        problems.add(key + ": must be a whole number between " + min + " and " + max);
        return null;
    }

    /** A boolean member; {@code null} if absent or JSON null. */
    public static Boolean bool(JsonObject json, String key, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value == JsonValue.TRUE || value == JsonValue.FALSE) {
            return value == JsonValue.TRUE;
        }
        problems.add(key + ": must be true or false");
        return null;
    }

    /**
     * One line of visible text ({@link TextSanitizer#singleLine}); {@code null} if it is invalid (problem added).
     */
    public static String singleLine(String value, String key, int maxLength, List<String> problems) {
        if (value == null) {
            problems.add(key + ": must not be empty");
            return null;
        }
        try {
            return TextSanitizer.singleLine(value, key, maxLength);
        } catch (IllegalArgumentException e) {
            String message = e.getMessage();
            problems.add(key + ": " + (message.startsWith(key + " ") ? message.substring(key.length() + 1) : message));
            return null;
        }
    }
}
