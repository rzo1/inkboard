package dev.inkboard.transit.config;

import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.transit.commute.DisplayWindow;
import dev.inkboard.transit.model.ProductClass;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Validation of a commute from the admin API's JSON, merged into the current values ({@code null} = create).
 *
 * <pre>
 * {name, personIds: ["1","2"], providerId, stopId, stopName, destinations: [..], via: [..], lines: [..],
 *  products: ["regional","bus",..], platforms: [..], walkingMinutes 0..180, maxRows 1..20, leadMinutes 0..120,
 *  refreshMinutes 1..30, enabled, windows: [{days: ["MON",..], start: "06:30", end: "08:00"|"24:00"}]}
 * </pre>
 * Windows follow the playlist rules: {@code HH:mm}, end exclusive, {@code 24:00} allowed as end, start == end
 * invalid, end before start = overnight (days = start days), at least one day per window.
 */
public final class CommuteInput {

    public static final int MAX_WINDOWS = 8;
    public static final int DEFAULT_WALKING = 5;
    public static final int DEFAULT_ROWS = 5;
    public static final int DEFAULT_LEAD = 10;
    public static final int DEFAULT_REFRESH = 3;

    private CommuteInput() {
    }

    /** @throws ApiError 400 with one detail per problem */
    public static CommuteRecord merge(CommuteRecord base, JsonObject json) {
        List<String> problems = new ArrayList<>();
        String name = base == null ? null : base.name();
        if (base == null || json.containsKey("name")) {
            name = Inputs.text(Inputs.string(json, "name", problems), 100, "name", problems).orElse(name);
        }
        List<PersonRef> persons = base == null ? List.of() : base.persons();
        if (json.containsKey("personIds")) {
            persons = persons(json, problems);
        }
        String providerId = base == null ? "efa-bw" : base.providerId();
        if (json.containsKey("providerId")) {
            providerId = Inputs.text(Inputs.string(json, "providerId", problems), 32, "providerId", problems)
                    .orElse(providerId);
        }
        String stopId = base == null ? null : base.stopId();
        if (base == null || json.containsKey("stopId")) {
            stopId = Inputs.text(Inputs.string(json, "stopId", problems), 100, "stopId", problems).orElse(stopId);
        }
        String stopName = base == null ? null : base.stopName();
        if (json.containsKey("stopName") || stopName == null) {
            String value = Inputs.string(json, "stopName", problems);
            stopName = value == null || value.isBlank() ? stopId
                    : Inputs.text(value, 200, "stopName", problems).orElse(stopName);
        }
        List<String> destinations = list(json, "destinations", base == null ? List.of() : base.destinations(),
                problems);
        List<String> via = list(json, "via", base == null ? List.of() : base.via(), problems);
        List<String> lines = list(json, "lines", base == null ? List.of() : base.lines(), problems);
        List<String> platforms = list(json, "platforms", base == null ? List.of() : base.platforms(), problems);
        Set<ProductClass> products = base == null ? Set.of() : base.products();
        if (json.containsKey("products")) {
            List<String> values = Inputs.strings(json, "products", 8, 20, problems);
            Set<ProductClass> parsed = EnumSet.noneOf(ProductClass.class);
            for (String value : values == null ? List.<String>of() : values) {
                Optional<ProductClass> product = CommuteRecord.parseProduct(value);
                if (product.isEmpty()) {
                    problems.add("products: unknown product '" + value + "'");
                } else {
                    parsed.add(product.get());
                }
            }
            products = parsed;
        }
        int walking = Inputs.integer(json, "walkingMinutes", base == null ? DEFAULT_WALKING : base.walkingMinutes(),
                0, 180, problems);
        int rows = Inputs.integer(json, "maxRows", base == null ? DEFAULT_ROWS : base.maxRows(), 1, 20, problems);
        int lead = Inputs.integer(json, "leadMinutes", base == null ? DEFAULT_LEAD : base.leadMinutes(), 0, 120,
                problems);
        int refresh = Inputs.integer(json, "refreshMinutes", base == null ? DEFAULT_REFRESH : base.refreshMinutes(),
                1, 30, problems);
        boolean enabled = Inputs.bool(json, "enabled", base == null || base.enabled(), problems);
        List<DisplayWindow> windows = base == null ? List.of() : base.windows();
        if (base == null || json.containsKey("windows")) {
            windows = windows(json.get("windows"), problems);
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        return new CommuteRecord(base == null ? 0 : base.id(), name, persons, providerId, stopId, stopName,
                destinations, via, lines, products, platforms, walking, rows, lead, refresh, enabled, windows);
    }

    private static List<String> list(JsonObject json, String key, List<String> current, List<String> problems) {
        if (!json.containsKey(key)) {
            return current;
        }
        List<String> values = Inputs.strings(json, key, 20, 100, problems);
        return values == null ? current : values;
    }

    private static List<PersonRef> persons(JsonObject json, List<String> problems) {
        JsonValue value = json.get("personIds");
        if (value == null || value == JsonValue.NULL) {
            return List.of();
        }
        if (!(value instanceof JsonArray array)) {
            problems.add("personIds: must be a list of person ids");
            return List.of();
        }
        List<PersonRef> result = new ArrayList<>();
        for (JsonValue element : array) {
            Optional<PersonRef> ref = element instanceof JsonString text ? PersonRef.parseId(text.getString())
                    : Optional.empty();
            if (ref.isEmpty()) {
                problems.add("personIds: must be a list of person ids");
                return List.of();
            }
            if (!result.contains(ref.get())) {
                result.add(ref.get());
            }
        }
        if (result.size() > 30) {
            problems.add("personIds: at most 30 persons");
        }
        return result;
    }

    private static List<DisplayWindow> windows(JsonValue value, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return List.of();
        }
        if (!(value instanceof JsonArray array)) {
            problems.add("windows: must be a list");
            return List.of();
        }
        if (array.size() > MAX_WINDOWS) {
            problems.add("windows: at most " + MAX_WINDOWS + " windows");
            return List.of();
        }
        List<DisplayWindow> result = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            String key = "windows[" + i + "]";
            if (!(array.get(i) instanceof JsonObject window)) {
                problems.add(key + ": must be an object {days, start, end}");
                continue;
            }
            Set<DayOfWeek> days = days(window.get("days"), key, problems);
            Integer start = minute(window.get("start"), false, key + ".start", problems);
            Integer end = minute(window.get("end"), true, key + ".end", problems);
            if (days == null || start == null || end == null) {
                continue;
            }
            if (start.equals(end)) {
                problems.add(key + ": start and end must differ");
                continue;
            }
            result.add(DisplayWindow.ofMinutes(days, start, end));
        }
        return result;
    }

    private static Set<DayOfWeek> days(JsonValue value, String key, List<String> problems) {
        if (!(value instanceof JsonArray array) || array.isEmpty()) {
            problems.add(key + ".days: at least one day (MON..SUN)");
            return null;
        }
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (JsonValue element : array) {
            DayOfWeek day = element instanceof JsonString text ? day(text.getString()) : null;
            if (day == null) {
                problems.add(key + ".days: days are MON, TUE, WED, THU, FRI, SAT, SUN");
                return null;
            }
            days.add(day);
        }
        return days;
    }

    private static DayOfWeek day(String code) {
        for (DayOfWeek day : DayOfWeek.values()) {
            if (day.name().substring(0, 3).equals(code.toUpperCase(Locale.ROOT))) {
                return day;
            }
        }
        return null;
    }

    private static Integer minute(JsonValue value, boolean end, String key, List<String> problems) {
        String text = value instanceof JsonString string ? string.getString() : null;
        if (end && "24:00".equals(text)) {
            return 1440;
        }
        if (text != null && text.matches("([01][0-9]|2[0-3]):[0-5][0-9]")) {
            int minute = Integer.parseInt(text.substring(0, 2)) * 60 + Integer.parseInt(text.substring(3));
            if (!end || minute > 0) {
                return minute;
            }
            return 1440; // an end of 00:00 means midnight after the start day
        }
        problems.add(key + ": must be a time HH:mm" + (end ? " (24:00 allowed)" : ""));
        return null;
    }

    /** {@code HH:mm} of a minute of the day; 1440 is {@code 24:00}. */
    public static String time(int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }

    /** {@code ["MON", ...]} in week order. */
    public static List<String> dayCodes(Set<DayOfWeek> days) {
        return days.stream().sorted().map(day -> day.name().substring(0, 3)).toList();
    }
}
