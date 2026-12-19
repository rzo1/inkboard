package dev.inkboard.weather.warnings;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonException;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.io.ByteArrayInputStream;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Parses the GeoJSON answer of DWD's GeoServer WFS ({@code typeNames=dwd:Warnungen_Gemeinden},
 * {@code outputFormat=application/json}) into {@link Warning}s. Pure logic.
 *
 * <ul>
 *   <li>Only {@code STATUS=Actual} (test and exercise messages are dropped; a missing status counts as actual) and
 *       no {@code MSGTYPE=Cancel}.</li>
 *   <li>Level from {@code SEVERITY}: Minor 1, Moderate 2, Severe 3, Extreme 4; anything else 1.</li>
 *   <li>Onset from {@code ONSET}, else {@code EFFECTIVE}, else {@code SENT}; a feature without any usable time, id
 *       or event is skipped.</li>
 *   <li>Texts: control and bidi characters removed, whitespace collapsed, length-limited.</li>
 *   <li>At most {@value #MAX_FEATURES} features are read (a point query returns a handful).</li>
 * </ul>
 */
public final class WarningsParser {

    static final int MAX_FEATURES = 500;
    static final int MAX_DEPTH = 64;
    static final int MAX_EVENT = 80;
    static final int MAX_HEADLINE = 200;
    static final int MAX_TEXT = 1000;
    static final int MAX_AREA = 100;

    private WarningsParser() {
    }

    /**
     * @throws WarningsParseException if the body is not a GeoJSON feature collection
     */
    public static List<Warning> parse(byte[] body) throws WarningsParseException {
        checkDepth(body);
        JsonObject root;
        try (JsonReader reader = Json.createReader(new ByteArrayInputStream(body))) {
            JsonValue value = reader.readValue();
            if (!(value instanceof JsonObject object)) {
                throw new WarningsParseException("DWD answer is not a JSON object");
            }
            root = object;
        } catch (StackOverflowError e) {
            throw new WarningsParseException("DWD answer is nested too deeply");
        } catch (JsonException | IllegalStateException e) {
            String start = new String(body, 0, Math.min(body.length, 40), java.nio.charset.StandardCharsets.UTF_8)
                    .strip();
            throw new WarningsParseException("DWD answer is not JSON" + (start.startsWith("<") ? " (XML: probably a "
                    + "WFS exception report)" : ""), e);
        }
        if (!"FeatureCollection".equals(string(root, "type")) || !(root.get("features") instanceof JsonArray features)) {
            throw new WarningsParseException("DWD answer is not a GeoJSON FeatureCollection");
        }
        List<Warning> warnings = new ArrayList<>();
        int count = 0;
        for (JsonValue value : features) {
            if (++count > MAX_FEATURES) {
                break;
            }
            if (value instanceof JsonObject feature && feature.get("properties") instanceof JsonObject properties) {
                Warning warning = warning(properties);
                if (warning != null) {
                    warnings.add(warning);
                }
            }
        }
        return warnings;
    }

    /**
     * The JSON-P reader recurses per nesting level without a limit, so a hostile or broken body of a few hundred
     * kilobytes of "[" would end in a {@link StackOverflowError}. GeoJSON of a warning is at most about 6 levels
     * deep (multipolygon coordinates); anything deeper than {@value #MAX_DEPTH} is rejected before parsing.
     * Brackets inside strings (with escapes) do not count.
     */
    static void checkDepth(byte[] body) throws WarningsParseException {
        int depth = 0;
        boolean inString = false;
        for (int i = 0; i < body.length; i++) {
            byte b = body[i];
            if (inString) {
                if (b == '\\') {
                    i++;
                } else if (b == '"') {
                    inString = false;
                }
            } else if (b == '"') {
                inString = true;
            } else if (b == '[' || b == '{') {
                if (++depth > MAX_DEPTH) {
                    throw new WarningsParseException("DWD answer is nested too deeply");
                }
            } else if (b == ']' || b == '}') {
                depth--;
            }
        }
    }

    /** One feature's properties, or {@code null} if it is not shown (test, cancel, unusable). */
    static Warning warning(JsonObject p) {
        String status = string(p, "STATUS");
        if (status != null && !status.equalsIgnoreCase("Actual")) {
            return null;
        }
        String msgType = string(p, "MSGTYPE");
        if (msgType != null && msgType.equalsIgnoreCase("Cancel")) {
            return null;
        }
        String id = clean(string(p, "IDENTIFIER"), 300);
        String event = clean(string(p, "EVENT"), MAX_EVENT);
        if (id.isEmpty() || event.isEmpty()) {
            return null;
        }
        Instant sent = time(p, "SENT");
        Instant effective = time(p, "EFFECTIVE");
        Instant onset = time(p, "ONSET");
        Instant start = onset != null ? onset : effective != null ? effective : sent;
        if (start == null) {
            return null;
        }
        Instant expires = time(p, "EXPIRES");
        if (expires != null && expires.isBefore(start)) {
            return null;
        }
        String headline = clean(string(p, "HEADLINE"), MAX_HEADLINE);
        String upperEvent = event.toUpperCase(Locale.GERMAN);
        String upperHeadline = headline.toUpperCase(Locale.GERMAN);
        WarningGroup group = WarningGroup.of(string(p, "EC_GROUP"), event);
        WarningKind kind;
        if (upperEvent.contains("VORABINFORMATION") || upperHeadline.contains("VORABINFORMATION")) {
            kind = WarningKind.PRELIMINARY;
        } else if (group == WarningGroup.HEAT || upperEvent.contains("HITZE")) {
            kind = WarningKind.HEAT;
        } else if (group == WarningGroup.UV || upperEvent.startsWith("UV")) {
            kind = WarningKind.UV;
        } else {
            kind = WarningKind.WARNING;
        }
        return new Warning(id, emptyToNull(clean(string(p, "EC_II"), 10)), event, group, kind,
                level(string(p, "SEVERITY")), headline, clean(string(p, "DESCRIPTION"), MAX_TEXT),
                clean(string(p, "INSTRUCTION"), MAX_TEXT), sent != null ? sent : start, start, expires,
                clean(string(p, "AREADESC"), MAX_AREA), cell(p.get("WARNCELLID")));
    }

    /** CAP severity to the DWD level. */
    public static int level(String severity) {
        if (severity == null) {
            return 1;
        }
        return switch (severity.strip().toLowerCase(Locale.ROOT)) {
            case "moderate" -> 2;
            case "severe" -> 3;
            case "extreme" -> 4;
            default -> 1;
        };
    }

    private static Long cell(JsonValue value) {
        if (value instanceof JsonNumber number) {
            try {
                return number.longValueExact();
            } catch (ArithmeticException e) {
                return null;
            }
        }
        if (value instanceof JsonString text) {
            try {
                return Long.valueOf(text.getString().strip());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static Instant time(JsonObject p, String key) {
        String text = string(p, key);
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(text.strip()).toInstant();
        } catch (DateTimeException e) {
            try {
                return Instant.parse(text.strip());
            } catch (DateTimeException again) {
                return null;
            }
        }
    }

    private static String string(JsonObject object, String key) {
        JsonValue value = object.get(key);
        return value instanceof JsonString text ? text.getString() : null;
    }

    private static String emptyToNull(String text) {
        return text.isEmpty() ? null : text;
    }

    /**
     * Removes control, format (incl. bidi) and private-use characters, collapses whitespace to single spaces and
     * cuts to {@code max} code points (with "…"). {@code null} gives {@code ""}.
     */
    static String clean(String text, int max) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(Math.min(text.length(), max + 8));
        boolean space = false;
        int codePoints = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            int type = Character.getType(cp);
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                space = sb.length() > 0;
                continue;
            }
            if (type == Character.CONTROL || type == Character.FORMAT || type == Character.PRIVATE_USE
                    || type == Character.SURROGATE || type == Character.UNASSIGNED) {
                continue;
            }
            if (codePoints >= max) {
                return sb.toString().strip() + "…";
            }
            if (space) {
                sb.append(' ');
                codePoints++;
                space = false;
            }
            sb.appendCodePoint(cp);
            codePoints++;
        }
        return sb.toString();
    }
}
