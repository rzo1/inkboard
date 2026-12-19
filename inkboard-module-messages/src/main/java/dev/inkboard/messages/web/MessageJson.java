package dev.inkboard.messages.web;

import dev.inkboard.messages.doc.DocumentParser;
import dev.inkboard.messages.doc.DocumentText;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.render.Glyphs;
import dev.inkboard.messages.schedule.Schedule;
import dev.inkboard.messages.store.Message;
import dev.inkboard.messages.store.Tags;
import dev.inkboard.spi.render.BundledFonts;
import dev.inkboard.spi.web.ApiError;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** JSON shapes of the messages API and strict parsing of client input. */
public final class MessageJson {

    public static final int MAX_TITLE_LENGTH = 100;
    /** Most addressee persons of one message (a household is small). */
    public static final int MAX_ADDRESSEES = 50;

    private static final Set<String> MESSAGE_KEYS = Set.of("title", "content", "enabled", "tags", "addressees",
            "schedule", "version", "id", "createdAt", "updatedAt", "activeNow", "warnings");

    private MessageJson() {
    }

    /**
     * {@code Message = {id, title, content, enabled, tags, addressees, schedule, version, createdAt,
     * updatedAt, activeNow, warnings}}; {@code addressees} are person ids as strings (like the
     * {@code PERSONS} fields of widget configurations), empty = for everybody.
     *
     * @param zone time zone for {@code activeNow}
     */
    public static JsonObjectBuilder message(Message message, Instant now, ZoneId zone) {
        return message(message, now, zone, false);
    }

    /** As above; {@code marksTrimmed}: the request had combining marks beyond the cap (warning). */
    public static JsonObjectBuilder message(Message message, Instant now, ZoneId zone, boolean marksTrimmed) {
        JsonArrayBuilder tags = Json.createArrayBuilder();
        message.tags().forEach(tags::add);
        return Json.createObjectBuilder()
                .add("id", message.id())
                .add("title", message.title())
                .add("content", message.content().toJson())
                .add("enabled", message.enabled())
                .add("tags", tags)
                .add("addressees", addressees(message.addressees()))
                .add("schedule", message.schedule().isAlways() ? JsonValue.NULL : message.schedule().toJson())
                .add("version", message.version())
                .add("createdAt", message.created().toString())
                .add("updatedAt", message.updated().toString())
                .add("activeNow", message.enabled() && message.schedule().activeAt(now, zone))
                .add("warnings", warnings(message.content(), marksTrimmed));
    }

    /** Person ids as a JSON array of strings ({@code ["1","2"]}). */
    public static JsonArrayBuilder addressees(List<Long> ids) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        ids.forEach(id -> array.add(Long.toString(id)));
        return array;
    }

    /**
     * Hints for the editor about the glyph coverage of the bundled font:
     * {@code [{code: "unsupported_characters", characters: ["😀"], codePoints: ["U+1F600"]},
     * {code: "symbols_drawn", characters: ["♥"]}]}; empty when everything is in the font.
     */
    public static JsonArray warnings(RichDocument document) {
        return warnings(document, false);
    }

    /**
     * As above, plus {@code {code: "combining_marks_trimmed", max: 4}} when the request carried more
     * combining marks per character than kept.
     */
    public static JsonArray warnings(RichDocument document, boolean marksTrimmed) {
        JsonArrayBuilder warnings = Json.createArrayBuilder();
        if (marksTrimmed) {
            warnings.add(Json.createObjectBuilder().add("code", "combining_marks_trimmed")
                    .add("max", DocumentParser.MAX_COMBINING_MARKS));
        }
        List<String> unsupported = Glyphs.unsupported(document, BundledFonts.get());
        if (!unsupported.isEmpty()) {
            JsonArrayBuilder characters = Json.createArrayBuilder();
            JsonArrayBuilder codePoints = Json.createArrayBuilder();
            for (String cluster : unsupported.subList(0, Math.min(20, unsupported.size()))) {
                characters.add(cluster);
                StringBuilder code = new StringBuilder();
                cluster.codePoints().forEach(cp -> code.append(code.isEmpty() ? "" : " ").append(DocumentText.hex(cp)));
                codePoints.add(code.toString());
            }
            warnings.add(Json.createObjectBuilder().add("code", "unsupported_characters")
                    .add("characters", characters).add("codePoints", codePoints));
        }
        List<String> symbols = Glyphs.substituted(document, BundledFonts.get());
        if (!symbols.isEmpty()) {
            JsonArrayBuilder characters = Json.createArrayBuilder();
            symbols.stream().limit(20).forEach(characters::add);
            warnings.add(Json.createObjectBuilder().add("code", "symbols_drawn").add("characters", characters));
        }
        return warnings.build();
    }

    /** Whether parsing this content drops combining marks beyond the cap (false if it is invalid). */
    public static boolean marksTrimmed(JsonValue content) {
        if (content == null) {
            return false;
        }
        boolean[] trimmed = new boolean[1];
        try {
            DocumentParser.parse(content, "content", trimmed);
        } catch (RuntimeException e) {
            return false;
        }
        return trimmed[0];
    }

    /**
     * Parses a create/update body strictly ({@code id, version, createdAt, updatedAt, activeNow,
     * warnings} are allowed and ignored, so a client can send back what it got).
     *
     * @throws ApiError 400 with every problem found
     */
    public static Message.Data data(JsonObject json) {
        List<String> problems = new ArrayList<>();
        for (String key : json.keySet()) {
            if (!MESSAGE_KEYS.contains(key)) {
                problems.add((key.length() > 40 ? key.substring(0, 40) : key) + ": unknown key");
            }
        }
        String title = title(json.get("title"), problems);
        RichDocument content = null;
        if (!json.containsKey("content")) {
            problems.add("content: required");
        } else {
            try {
                content = DocumentParser.parse(json.get("content"), "content");
                if (content.isBlank()) {
                    problems.add("content: must contain visible text");
                }
            } catch (DocumentParser.InvalidDocumentException e) {
                problems.addAll(e.problems());
            }
        }
        boolean enabled = true;
        JsonValue enabledValue = json.get("enabled");
        if (enabledValue == JsonValue.FALSE) {
            enabled = false;
        } else if (enabledValue != null && enabledValue != JsonValue.TRUE) {
            problems.add("enabled: must be true or false");
        }
        List<String> tags = tags(json.get("tags"), problems);
        List<Long> addressees = addressees(json.get("addressees"), "addressees", problems);
        Schedule schedule = Schedule.parse(json.get("schedule"), "schedule", problems);
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        return new Message.Data(title, content, enabled, tags, addressees, schedule);
    }

    private static String title(JsonValue value, List<String> problems) {
        if (!(value instanceof JsonString string)) {
            problems.add("title: required, a string");
            return null;
        }
        String text;
        try {
            text = DocumentText.normalize(string.getString()).replaceAll("\\s+", " ").strip();
        } catch (DocumentText.InvalidTextException e) {
            problems.add("title: " + e.getMessage());
            return null;
        }
        if (!DocumentText.hasVisible(text)) {
            problems.add("title: required");
            return null;
        }
        if (DocumentText.length(text) > MAX_TITLE_LENGTH) {
            problems.add("title: at most " + MAX_TITLE_LENGTH + " characters");
            return null;
        }
        return text;
    }

    /**
     * Addressee person ids: missing or {@code null} = none; else an array of at most {@value #MAX_ADDRESSEES}
     * person ids, each a string of digits ({@code "2"}, as in widget configurations) or a whole number.
     * Duplicates collapse. Whether the persons exist is checked by the resource ({@code unknown_person}).
     */
    public static List<Long> addressees(JsonValue value, String field, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return List.of();
        }
        if (!(value instanceof JsonArray array) || array.size() > MAX_ADDRESSEES) {
            problems.add(field + ": must be an array of at most " + MAX_ADDRESSEES + " person ids");
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        for (JsonValue item : array) {
            Long id = null;
            if (item instanceof JsonString text && text.getString().matches("[0-9]{1,18}")) {
                id = Long.parseLong(text.getString());
            } else if (item instanceof jakarta.json.JsonNumber number && number.isIntegral()
                    && number.bigDecimalValue().signum() > 0
                    && number.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(Long.MAX_VALUE)) <= 0) {
                id = number.longValueExact();
            }
            if (id == null || id <= 0) {
                problems.add(field + ": must be an array of person ids");
                return List.of();
            }
            ids.add(id);
        }
        return ids.stream().distinct().sorted().toList();
    }

    private static List<String> tags(JsonValue value, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return List.of();
        }
        if (!(value instanceof JsonArray array) || array.size() > Tags.MAX_TAGS
                || array.stream().anyMatch(tag -> !(tag instanceof JsonString))) {
            problems.add("tags: must be an array of at most " + Tags.MAX_TAGS + " strings");
            return List.of();
        }
        try {
            return Tags.normalize(array.getValuesAs(JsonString.class).stream().map(JsonString::getString).toList());
        } catch (IllegalArgumentException e) {
            problems.add("tags: " + e.getMessage());
            return List.of();
        }
    }
}
