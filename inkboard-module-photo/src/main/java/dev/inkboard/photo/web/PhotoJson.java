package dev.inkboard.photo.web;

import dev.inkboard.photo.store.Photo;
import dev.inkboard.photo.store.Tags;
import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.text.TextSanitizer;
import dev.inkboard.spi.web.ApiError;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** JSON of the photo API: {@link #photo} for answers, {@link #data} for a validated edit. */
final class PhotoJson {

    static final int MAX_CAPTION = 300;
    static final int MAX_ALBUM = 60;
    static final int MAX_PERSONS = 20;
    static final Set<String> EDIT_KEYS = Set.of("version", "caption", "takenOn", "album", "tags", "persons",
            "enabled", "focal");

    private PhotoJson() {
    }

    static JsonObjectBuilder photo(Photo photo) {
        JsonArrayBuilder tags = Json.createArrayBuilder();
        photo.tags().forEach(tags::add);
        JsonArrayBuilder persons = Json.createArrayBuilder();
        photo.persons().forEach(persons::add);
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", photo.id())
                .add("caption", photo.caption())
                .add("album", photo.album())
                .add("tags", tags)
                .add("persons", persons)
                .add("enabled", photo.enabled())
                .add("focal", Json.createObjectBuilder().add("x", photo.focalX()).add("y", photo.focalY()))
                .add("width", photo.width())
                .add("height", photo.height())
                .add("bytes", photo.masterBytes())
                .add("version", photo.version())
                .add("createdAt", photo.created().toString())
                .add("updatedAt", photo.updated().toString())
                .add("thumbUrl", "/api" + PhotoResource.PATH + "/" + photo.id() + "/thumb.jpg?v=" + photo.version());
        if (photo.takenOn() == null) {
            json.addNull("takenOn");
        } else {
            json.add("takenOn", photo.takenOn().toString());
        }
        return json;
    }

    /**
     * The edit of a photo: every key that is present replaces the current value, absent keys keep it.
     *
     * @throws ApiError 400 with every problem
     */
    static Photo.Data data(JsonObject json, Photo current) {
        List<String> problems = new ArrayList<>();
        for (String key : json.keySet()) {
            if (!EDIT_KEYS.contains(key)) {
                problems.add(safe(key) + ": unknown key");
            }
        }
        String caption = current.caption();
        if (json.containsKey("caption")) {
            caption = text(json.get("caption"), "caption", MAX_CAPTION, problems);
        }
        String album = current.album();
        if (json.containsKey("album")) {
            album = text(json.get("album"), "album", MAX_ALBUM, problems);
        }
        LocalDate takenOn = current.takenOn();
        if (json.containsKey("takenOn")) {
            takenOn = date(json.get("takenOn"), problems);
        }
        List<String> tags = current.tags();
        if (json.containsKey("tags")) {
            tags = tags(json.get("tags"), problems);
        }
        List<Long> persons = current.persons();
        if (json.containsKey("persons")) {
            persons = persons(json.get("persons"), problems);
        }
        boolean enabled = current.enabled();
        if (json.containsKey("enabled")) {
            JsonValue value = json.get("enabled");
            if (value == JsonValue.TRUE || value == JsonValue.FALSE) {
                enabled = value == JsonValue.TRUE;
            } else {
                problems.add("enabled: must be true or false");
            }
        }
        double focalX = current.focalX();
        double focalY = current.focalY();
        if (json.containsKey("focal")) {
            if (json.get("focal") instanceof JsonObject focal && focal.keySet().equals(Set.of("x", "y"))
                    && unit(focal.get("x")) && unit(focal.get("y"))) {
                focalX = focal.getJsonNumber("x").doubleValue();
                focalY = focal.getJsonNumber("y").doubleValue();
            } else {
                problems.add("focal: must be {x, y} with numbers from 0 to 1");
            }
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        return new Photo.Data(caption, takenOn, album, tags, persons, enabled, focalX, focalY);
    }

    private static boolean unit(JsonValue value) {
        if (!(value instanceof JsonNumber number)) {
            return false;
        }
        double v = number.doubleValue();
        return Double.isFinite(v) && v >= 0 && v <= 1;
    }

    /** Optional one-line text: {@code ""} for null/blank, else sanitized ({@link TextSanitizer#singleLine}). */
    static String text(JsonValue value, String field, int max, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return "";
        }
        if (!(value instanceof JsonString string)) {
            problems.add(field + ": must be a string");
            return "";
        }
        if (string.getString().isBlank()) {
            return "";
        }
        try {
            return TextSanitizer.singleLine(string.getString(), field, max);
        } catch (IllegalArgumentException e) {
            problems.add(field + ": " + e.getMessage().replaceFirst("^" + field + "\\s*", ""));
            return "";
        }
    }

    private static LocalDate date(JsonValue value, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonString string) {
            try {
                LocalDate date = LocalDate.parse(string.getString().strip());
                if (date.getYear() >= 1800 && date.getYear() <= 2999) {
                    return date;
                }
            } catch (DateTimeParseException e) {
                // reported below
            }
        }
        problems.add("takenOn: must be a date YYYY-MM-DD or null");
        return null;
    }

    static List<String> tags(JsonValue value, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return List.of();
        }
        if (!(value instanceof JsonArray array) || !array.stream().allMatch(JsonString.class::isInstance)) {
            problems.add("tags: must be an array of strings");
            return List.of();
        }
        try {
            return Tags.normalize(array.getValuesAs(JsonString.class).stream().map(JsonString::getString).toList());
        } catch (IllegalArgumentException e) {
            problems.add("tags: " + e.getMessage());
            return List.of();
        }
    }

    static List<Long> persons(JsonValue value, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return List.of();
        }
        if (!(value instanceof JsonArray array)) {
            problems.add("persons: must be an array of person ids");
            return List.of();
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (JsonValue item : array) {
            if (item instanceof JsonNumber number && number.isIntegral() && number.longValue() > 0
                    && number.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(Long.MAX_VALUE)) <= 0) {
                ids.add(number.longValue());
            } else if (item instanceof JsonString text && PersonRef.isValidId(text.getString())) {
                ids.add(Long.parseLong(text.getString()));
            } else {
                problems.add("persons: must be an array of person ids");
                return List.of();
            }
        }
        if (ids.size() > MAX_PERSONS) {
            problems.add("persons: at most " + MAX_PERSONS);
        }
        return List.copyOf(ids);
    }

    static String safe(String key) {
        StringBuilder safe = new StringBuilder();
        key.codePoints().limit(40).forEach(cp -> safe.append(cp >= 0x20 && cp < 0x7F ? (char) cp : '?'));
        return safe.toString();
    }
}
