package dev.inkboard.core.person;

import dev.inkboard.core.web.ApiException;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.JsonRequests;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The editable properties of a person, validated. Built from the JSON of the admin API by merging
 * the given properties into the current (or default) values.
 *
 * @param marker {@code null} on create = pick a free one
 */
public record PersonData(String name, String shortLabel, PersonMarker marker, Integer sortOrder, boolean active) {

    private static final String STYLES = java.util.Arrays.stream(PersonMarker.Style.values())
            .map(PersonMarker.Style::wireName).collect(java.util.stream.Collectors.joining(", "));

    /**
     * Merges {@code json} ({@code {name?, shortLabel?, marker?: {tone, style}, sortOrder?, active?}}) into
     * {@code base}.
     *
     * @param base current values, or {@code null} when a person is created ({@code name} is then required)
     * @throws ApiException 400 {@code validation_failed} with one detail per problem
     */
    public static PersonData merge(Person base, JsonObject json) {
        List<String> problems = new ArrayList<>();
        String name = base == null ? null : base.name();
        if (json.containsKey("name") || base == null) {
            name = text(json, "name", Person.MAX_NAME, problems);
        }
        String shortLabel = base == null ? null : base.shortLabel();
        if (json.containsKey("shortLabel") && json.get("shortLabel") != JsonValue.NULL) {
            shortLabel = text(json, "shortLabel", Person.MAX_SHORT_LABEL, problems);
        } else if (base == null && name != null) {
            shortLabel = defaultShortLabel(name);
        }
        PersonMarker marker = base == null ? null : base.marker();
        if (json.containsKey("marker") && json.get("marker") != JsonValue.NULL) {
            marker = marker(json.get("marker"), problems);
        }
        Integer sortOrder = base == null ? null : base.sortOrder();
        if (json.containsKey("sortOrder") && json.get("sortOrder") != JsonValue.NULL) {
            sortOrder = number(json, "sortOrder", problems);
        }
        boolean active = base == null || base.active();
        if (json.containsKey("active")) {
            try {
                Boolean value = JsonRequests.bool(json, "active");
                active = value == null ? active : value;
            } catch (ApiError e) {
                problems.add("active: must be true or false");
            }
        }
        if (!problems.isEmpty()) {
            throw new ApiException(400, "validation_failed", "The person is not valid", problems);
        }
        return new PersonData(name, shortLabel, marker, sortOrder, active);
    }

    /** The first two letters of the name in upper case ("Anna" -> "AN"). */
    static String defaultShortLabel(String name) {
        StringBuilder label = new StringBuilder();
        name.codePoints().filter(Character::isLetterOrDigit).limit(2).forEach(label::appendCodePoint);
        String result = label.toString().toUpperCase(Locale.ROOT);
        if (result.codePointCount(0, result.length()) > Person.MAX_SHORT_LABEL || result.isEmpty()) {
            return name.substring(0, name.offsetByCodePoints(0, 1));
        }
        return result;
    }

    private static String text(JsonObject json, String key, int maxCodePoints, List<String> problems) {
        String value;
        try {
            value = JsonRequests.string(json, key);
        } catch (ApiError e) {
            problems.add(key + ": must be a string");
            return null;
        }
        Optional<String> problem = PersonText.problem(value, maxCodePoints);
        if (problem.isPresent()) {
            problems.add(key + ": " + problem.get());
            return null;
        }
        return PersonText.clean(value);
    }

    private static Integer number(JsonObject json, String key, List<String> problems) {
        try {
            Integer value = JsonRequests.integer(json, key);
            if (value != null && (value < 0 || value > 1_000_000)) {
                problems.add(key + ": must be between 0 and 1000000");
                return null;
            }
            return value;
        } catch (ApiError e) {
            problems.add(key + ": must be a whole number");
            return null;
        }
    }

    private static PersonMarker marker(JsonValue value, List<String> problems) {
        if (!(value instanceof JsonObject json)) {
            problems.add("marker: must be an object {tone, style}");
            return null;
        }
        Integer tone;
        String styleName;
        try {
            tone = JsonRequests.integer(json, "tone");
            styleName = JsonRequests.string(json, "style");
        } catch (ApiError e) {
            problems.add("marker: must be {tone: 0..15, style: " + STYLES.replace(", ", "|") + "}");
            return null;
        }
        Optional<PersonMarker.Style> style = PersonMarker.Style.parse(styleName);
        if (tone == null) {
            problems.add("marker.tone: required");
        }
        if (style.isEmpty()) {
            problems.add("marker.style: must be one of " + STYLES);
        }
        if (tone == null || style.isEmpty()) {
            return null;
        }
        Optional<String> problem = PersonMarker.problem(tone, style.get());
        if (problem.isPresent()) {
            problems.add("marker.tone: " + problem.get());
            return null;
        }
        return new PersonMarker(tone, style.get());
    }
}
