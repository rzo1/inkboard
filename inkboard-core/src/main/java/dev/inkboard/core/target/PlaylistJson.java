package dev.inkboard.core.target;

import dev.inkboard.core.kindle.PageWindow;
import dev.inkboard.core.kindle.Playlist;
import dev.inkboard.core.web.ApiException;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * JSON form of a target's playlist in the admin API (frontend contract "Playlist"):
 * {@code {version, entries: [{pageId, enabled, validFrom: "YYYY-MM-DD"|null, validUntil: "YYYY-MM-DD"|null,
 * exclusive, windows: [{start: "HH:mm", end: "HH:mm"|"24:00", days: ["MON", ...], refreshMinutes?: 1..30}]}]}}
 * ({@code expired} in answers only). Pure: parsing with field problems such as
 * {@code entries[1].windows[0].end: ...}, and writing.
 */
public final class PlaylistJson {

    /** Most time windows of one playlist entry. */
    public static final int MAX_WINDOWS_PER_ENTRY = 20;

    private PlaylistJson() {
    }

    /** A playlist as sent by the editor: the version it is based on (or none) and its entries. */
    public record Input(Integer version, List<Playlist.Entry> entries) {
    }

    /**
     * Parses {@code {version, entries}}.
     *
     * @param versionRequired a save needs the version it is based on; the check of a draft does not
     * @throws ApiException 400 {@code validation_failed} with one detail per problem
     */
    public static Input parse(JsonObject json, boolean versionRequired) {
        List<String> problems = new ArrayList<>();
        Integer version = null;
        JsonValue versionValue = json.get("version");
        if (versionValue instanceof JsonNumber number && number.isIntegral()) {
            try {
                version = number.intValueExact();
            } catch (ArithmeticException e) {
                problems.add("version: must be an integer");
            }
        } else if (versionValue != null && versionValue != JsonValue.NULL || versionRequired) {
            problems.add("version: " + (versionValue == null ? "required" : "must be an integer"));
        }
        List<Playlist.Entry> entries = entries(json.get("entries"), problems);
        if (!problems.isEmpty()) {
            throw new ApiException(400, "validation_failed", "The playlist is not valid", problems);
        }
        return new Input(version, entries);
    }

    private static List<Playlist.Entry> entries(JsonValue value, List<String> problems) {
        if (!(value instanceof JsonArray array)) {
            problems.add("entries: " + (value == null ? "required" : "must be an array"));
            return List.of();
        }
        if (array.size() > TargetService.MAX_PAGES_PER_TARGET) {
            problems.add("entries: at most " + TargetService.MAX_PAGES_PER_TARGET + " entries");
            return List.of();
        }
        List<Playlist.Entry> entries = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            String where = "entries[" + i + "]";
            if (!(array.get(i) instanceof JsonObject entry)) {
                problems.add(where + ": must be an object");
                continue;
            }
            String pageId = entry.get("pageId") instanceof JsonString text ? text.getString() : null;
            if (pageId == null || pageId.isBlank() || pageId.length() > 64) {
                problems.add(where + ".pageId: required");
            } else if (!seen.add(pageId)) {
                problems.add(where + ".pageId: the page is listed twice");
            }
            JsonValue enabledValue = entry.get("enabled");
            boolean enabled = true;
            if (enabledValue == JsonValue.FALSE) {
                enabled = false;
            } else if (enabledValue != null && enabledValue != JsonValue.TRUE && enabledValue != JsonValue.NULL) {
                problems.add(where + ".enabled: must be true or false");
            }
            JsonValue exclusiveValue = entry.get("exclusive");
            boolean exclusive = false;
            if (exclusiveValue == JsonValue.TRUE) {
                exclusive = true;
            } else if (exclusiveValue != null && exclusiveValue != JsonValue.FALSE && exclusiveValue != JsonValue.NULL) {
                problems.add(where + ".exclusive: must be true or false");
            }
            int before = problems.size();
            LocalDate validFrom = date(entry, "validFrom", where, problems);
            LocalDate validUntil = date(entry, "validUntil", where, problems);
            if (validFrom != null && validUntil != null) {
                if (validFrom.isAfter(validUntil)) {
                    problems.add(where + ".validUntil: must not be before validFrom");
                } else if (ChronoUnit.DAYS.between(validFrom, validUntil) + 1 > Playlist.Entry.MAX_RANGE_DAYS) {
                    problems.add(where + ".validUntil: the date range is at most " + Playlist.Entry.MAX_RANGE_DAYS
                            + " days");
                }
            }
            List<PageWindow> windows = windows(entry.get("windows"), where, problems);
            if (problems.size() == before) {
                entries.add(new Playlist.Entry(pageId, enabled, windows, validFrom, validUntil, exclusive));
            }
        }
        return entries;
    }

    private static List<PageWindow> windows(JsonValue value, String where, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return List.of();
        }
        if (!(value instanceof JsonArray array)) {
            problems.add(where + ".windows: must be an array");
            return List.of();
        }
        if (array.size() > MAX_WINDOWS_PER_ENTRY) {
            problems.add(where + ".windows: at most " + MAX_WINDOWS_PER_ENTRY + " windows");
            return List.of();
        }
        List<PageWindow> windows = new ArrayList<>();
        for (int j = 0; j < array.size(); j++) {
            String at = where + ".windows[" + j + "]";
            if (!(array.get(j) instanceof JsonObject window)) {
                problems.add(at + ": must be an object");
                continue;
            }
            Integer start = time(window, "start", false, at, problems);
            Integer end = time(window, "end", true, at, problems);
            Set<DayOfWeek> days = days(window.get("days"), at, problems);
            Integer refresh = refreshMinutes(window.get("refreshMinutes"), at, problems);
            if (start != null && end != null && start.equals(end)) {
                problems.add(at + ".end: must differ from the start");
                continue;
            }
            if (start != null && end != null && days != null) {
                // "00:00" as an end is the end of the day, like "24:00" (what <input type="time"> produces and the
                // editor's model accepts); stored and answered as 24:00
                int endMinute = end == 0 ? PageWindow.END_OF_DAY : end;
                try {
                    windows.add(new PageWindow(start, endMinute, days, refresh));
                } catch (IllegalArgumentException e) {
                    // never a 500: whatever the domain rejects is a field error of this window
                    problems.add(at + ": " + e.getMessage());
                }
            }
        }
        return windows;
    }

    private static Integer refreshMinutes(JsonValue value, String at, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonNumber number && number.isIntegral()) {
            try {
                int minutes = number.intValueExact();
                if (minutes >= PageWindow.MIN_REFRESH && minutes <= PageWindow.MAX_REFRESH) {
                    return minutes;
                }
            } catch (ArithmeticException e) {
                // out of int range: the problem below
            }
        }
        problems.add(at + ".refreshMinutes: must be " + PageWindow.MIN_REFRESH + ".." + PageWindow.MAX_REFRESH
                + " minutes or null");
        return null;
    }

    /** {@code YYYY-MM-DD} (strict, years 2000..2999) or null/missing. */
    private static LocalDate date(JsonObject entry, String key, String where, List<String> problems) {
        JsonValue value = entry.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonString text && text.getString().matches("2\\d{3}-\\d{2}-\\d{2}")) {
            try {
                return LocalDate.parse(text.getString());
            } catch (java.time.format.DateTimeParseException e) {
                // e.g. 2026-02-30: the problem below
            }
        }
        problems.add(where + "." + key + ": must be a date YYYY-MM-DD or null");
        return null;
    }

    private static Integer time(JsonObject window, String key, boolean end, String at, List<String> problems) {
        String text = window.get(key) instanceof JsonString string ? string.getString() : null;
        try {
            return PageWindow.parseTime(text, end);
        } catch (IllegalArgumentException e) {
            problems.add(at + "." + key + ": must be HH:mm" + (end ? " (00:00..24:00)" : " (00:00..23:59)"));
            return null;
        }
    }

    private static Set<DayOfWeek> days(JsonValue value, String at, List<String> problems) {
        if (!(value instanceof JsonArray array) || array.isEmpty()) {
            problems.add(at + ".days: at least one weekday");
            return null;
        }
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (JsonValue element : array) {
            DayOfWeek day = element instanceof JsonString text ? day(text.getString()) : null;
            if (day == null) {
                problems.add(at + ".days: weekdays are MON, TUE, WED, THU, FRI, SAT, SUN");
                return null;
            }
            if (!days.add(day)) {
                problems.add(at + ".days: " + text(day) + " is listed twice");
                return null;
            }
        }
        return days;
    }

    private static DayOfWeek day(String code) {
        for (DayOfWeek day : DayOfWeek.values()) {
            if (text(day).equals(code)) {
                return day;
            }
        }
        return null;
    }

    private static String text(DayOfWeek day) {
        return day.name().substring(0, 3).toUpperCase(Locale.ROOT);
    }

    /** {@code HH:mm}, {@code 24:00} for the end of the day. */
    public static String time(int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }

    /** The playlist in its JSON form, without {@code expired} (a draft). */
    public static JsonObjectBuilder json(int version, List<Playlist.Entry> entries) {
        return json(version, entries, null);
    }

    /**
     * The playlist in its JSON form.
     *
     * @param today the target's local date: adds {@code expired} per entry (date range entirely before it); may be
     *              {@code null}
     */
    public static JsonObjectBuilder json(int version, List<Playlist.Entry> entries, LocalDate today) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (Playlist.Entry entry : entries) {
            JsonArrayBuilder windows = Json.createArrayBuilder();
            for (PageWindow window : entry.windows()) {
                JsonArrayBuilder days = Json.createArrayBuilder();
                window.days().stream().sorted().forEach(day -> days.add(text(day)));
                JsonObjectBuilder json = Json.createObjectBuilder()
                        .add("start", time(window.startMinute()))
                        .add("end", time(window.endMinute()))
                        .add("days", days);
                // only when set: a window without its own interval keeps the M7 shape
                if (window.refreshMinutes() != null) {
                    json.add("refreshMinutes", window.refreshMinutes());
                }
                windows.add(json);
            }
            JsonObjectBuilder json = Json.createObjectBuilder()
                    .add("pageId", entry.pageId())
                    .add("enabled", entry.enabled());
            dateOrNull(json, "validFrom", entry.validFrom());
            dateOrNull(json, "validUntil", entry.validUntil());
            json.add("exclusive", entry.exclusive());
            if (today != null) {
                json.add("expired", entry.expired(today));
            }
            array.add(json.add("windows", windows));
        }
        return Json.createObjectBuilder().add("version", version).add("entries", array);
    }

    private static void dateOrNull(JsonObjectBuilder json, String key, LocalDate date) {
        if (date == null) {
            json.addNull(key);
        } else {
            json.add(key, date.toString());
        }
    }
}
