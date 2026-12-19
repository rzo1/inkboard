package dev.inkboard.messages.schedule;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * When a message may be shown, evaluated in the target's time zone. Every part is optional; an
 * empty schedule is always active.
 *
 * <p>Same semantics as the playlist windows of the core (binding rules P2/P3, {@code PageWindow}),
 * implemented here because the core class is not part of the SPI:
 * <ul>
 *   <li>Evaluated in the target's local <em>wall time</em>. A boundary inside a skipped hour (DST
 *       spring forward) takes effect at the first instant after the gap; in the repeated hour (fall
 *       back) a window that covers it is active in both occurrences.</li>
 *   <li>Start inclusive, end exclusive; {@code 24:00} is a valid end; {@code end < start} is an
 *       overnight window; {@code start == end} is invalid.</li>
 *   <li>{@code days} and the date range refer to the local day the window <em>starts</em> on (an
 *       overnight window 22:00–02:00 on Friday is still active Saturday 01:00). Without a time
 *       window they are whole local days.</li>
 * </ul>
 *
 * @param from        first local day, or {@code null}
 * @param until       last local day (inclusive), or {@code null}
 * @param days        weekdays; empty means every day
 * @param startMinute minute of the day the window starts, 0..1439, or {@code null} (all day)
 * @param endMinute   minute of the day it ends, 1..1440, or {@code null}; set together with the start
 */
public record Schedule(LocalDate from, LocalDate until, Set<DayOfWeek> days, Integer startMinute, Integer endMinute) {

    public static final int END_OF_DAY = 24 * 60;
    public static final Schedule ALWAYS = new Schedule(null, null, Set.of(), null, null);

    public Schedule {
        days = days == null || days.isEmpty() ? Set.of() : Set.copyOf(days);
        if (from != null && until != null && until.isBefore(from)) {
            throw new IllegalArgumentException("until must not be before from");
        }
        if ((startMinute == null) != (endMinute == null)) {
            throw new IllegalArgumentException("start and end only together");
        }
        if (startMinute != null) {
            if (startMinute < 0 || startMinute >= END_OF_DAY) {
                throw new IllegalArgumentException("start must be 00:00..23:59");
            }
            if (endMinute < 1 || endMinute > END_OF_DAY) {
                throw new IllegalArgumentException("end must be 00:01..24:00");
            }
            if (startMinute.equals(endMinute)) {
                throw new IllegalArgumentException("start and end must differ");
            }
        }
    }

    public boolean isAlways() {
        return from == null && until == null && days.isEmpty() && startMinute == null;
    }

    public boolean hasTimeWindow() {
        return startMinute != null;
    }

    /** Whether the schedule is active at an instant in a time zone. */
    public boolean activeAt(Instant instant, ZoneId zone) {
        return activeAt(LocalDateTime.ofInstant(instant, zone));
    }

    /** Whether the schedule is active at this local wall time. */
    public boolean activeAt(LocalDateTime local) {
        LocalDate today = local.toLocalDate();
        if (startMinute == null) {
            return dayAllowed(today);
        }
        return activeFrom(local, today) || activeFrom(local, today.minusDays(1));
    }

    private boolean activeFrom(LocalDateTime local, LocalDate startDay) {
        if (!dayAllowed(startDay)) {
            return false;
        }
        LocalDateTime start = startDay.atStartOfDay().plusMinutes(startMinute);
        LocalDateTime end = endMinute > startMinute
                ? startDay.atStartOfDay().plusMinutes(endMinute)
                : startDay.plusDays(1).atStartOfDay().plusMinutes(endMinute);
        return !local.isBefore(start) && local.isBefore(end);
    }

    private boolean dayAllowed(LocalDate day) {
        if (from != null && day.isBefore(from)) {
            return false;
        }
        if (until != null && day.isAfter(until)) {
            return false;
        }
        return days.isEmpty() || days.contains(day.getDayOfWeek());
    }

    // ---- JSON ---------------------------------------------------------------------------------

    /** {@code {from, until, days, start, end}}; nulls for what is not set. */
    public JsonObject toJson() {
        JsonObjectBuilder json = Json.createObjectBuilder();
        add(json, "from", from == null ? null : from.toString());
        add(json, "until", until == null ? null : until.toString());
        JsonArrayBuilder array = Json.createArrayBuilder();
        days.stream().sorted().forEach(day -> array.add(day.name().substring(0, 3)));
        json.add("days", array);
        add(json, "start", startMinute == null ? null : formatTime(startMinute));
        add(json, "end", endMinute == null ? null : formatTime(endMinute));
        return json.build();
    }

    private static void add(JsonObjectBuilder json, String key, String value) {
        if (value == null) {
            json.addNull(key);
        } else {
            json.add(key, value);
        }
    }

    /**
     * Parses the JSON form strictly; {@code null} or JSON null is {@link #ALWAYS}.
     *
     * @param problems receives {@code "<path>.<key>: <problem>"}
     * @return the schedule, or {@code null} if there were problems
     */
    public static Schedule parse(JsonValue value, String path, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return ALWAYS;
        }
        if (!(value instanceof JsonObject json)) {
            problems.add(path + ": must be an object {from, until, days, start, end} or null");
            return null;
        }
        int before = problems.size();
        for (String key : json.keySet()) {
            if (!Set.of("from", "until", "days", "start", "end").contains(key)) {
                problems.add(path + "." + (key.length() > 40 ? key.substring(0, 40) : key) + ": unknown key");
            }
        }
        LocalDate from = date(json, "from", path, problems);
        LocalDate until = date(json, "until", path, problems);
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        JsonValue daysValue = json.get("days");
        if (daysValue != null && daysValue != JsonValue.NULL) {
            if (!(daysValue instanceof JsonArray array) || array.size() > 7) {
                problems.add(path + ".days: must be an array of MON..SUN");
            } else {
                for (JsonValue day : array) {
                    DayOfWeek parsed = day instanceof JsonString text ? parseDay(text.getString()) : null;
                    if (parsed == null || !days.add(parsed)) {
                        problems.add(path + ".days: must be distinct values of MON..SUN");
                        break;
                    }
                }
            }
        }
        Integer start = time(json, "start", false, path, problems);
        Integer end = time(json, "end", true, path, problems);
        if (problems.size() != before) {
            return null;
        }
        if (from != null && until != null && until.isBefore(from)) {
            problems.add(path + ".until: must not be before from");
            return null;
        }
        if ((start == null) != (end == null)) {
            problems.add(path + ".end: start and end only together");
            return null;
        }
        if (start != null && start.equals(end)) {
            problems.add(path + ".end: must differ from start");
            return null;
        }
        if (start != null && start == END_OF_DAY) {
            problems.add(path + ".start: 24:00 is only allowed as an end");
            return null;
        }
        return new Schedule(from, until, days, start, end);
    }

    private static LocalDate date(JsonObject json, String key, String path, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonString text && text.getString().matches("\\d{4}-\\d{2}-\\d{2}")) {
            try {
                return LocalDate.parse(text.getString());
            } catch (DateTimeParseException e) {
                // reported below
            }
        }
        problems.add(path + "." + key + ": must be a date YYYY-MM-DD");
        return null;
    }

    private static Integer time(JsonObject json, String key, boolean end, String path, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonString text) {
            if ("24:00".equals(text.getString())) {
                return END_OF_DAY;
            }
            if (text.getString().matches("\\d{2}:\\d{2}")) {
                try {
                    LocalTime time = LocalTime.parse(text.getString());
                    return time.getHour() * 60 + time.getMinute();
                } catch (DateTimeParseException e) {
                    // reported below
                }
            }
        }
        problems.add(path + "." + key + ": must be HH:mm" + (end ? " or 24:00" : ""));
        return null;
    }

    static DayOfWeek parseDay(String code) {
        for (DayOfWeek day : DayOfWeek.values()) {
            if (day.name().substring(0, 3).equals(code)) {
                return day;
            }
        }
        return null;
    }

    public static String formatTime(int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }

    /** {@code MON,TUE,...} in week order, empty for every day (storage form). */
    public static String formatDays(Set<DayOfWeek> days) {
        return days.stream().sorted().map(day -> day.name().substring(0, 3)).collect(Collectors.joining(","));
    }

    /** Inverse of {@link #formatDays(Set)}. */
    public static Set<DayOfWeek> parseDays(String text) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        if (text == null || text.isBlank()) {
            return days;
        }
        List<String> unknown = new ArrayList<>();
        for (String part : text.split(",")) {
            DayOfWeek day = parseDay(part.strip());
            if (day == null) {
                unknown.add(part);
            } else {
                days.add(day);
            }
        }
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("unknown days " + unknown);
        }
        return days;
    }
}
