package dev.inkboard.mealplan.web;

import dev.inkboard.mealplan.domain.CopyResult;
import dev.inkboard.mealplan.domain.IsoWeek;
import dev.inkboard.mealplan.domain.LocalizedName;
import dev.inkboard.mealplan.domain.MealConflict;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealSlot;
import dev.inkboard.mealplan.domain.MealSuggestion;
import dev.inkboard.mealplan.domain.WeekPlan;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.JsonRequests;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

/** JSON shapes of the meal plan API and defensive reading of request bodies. */
final class MealJson {

    /** Largest accepted request body (the core's request guard limits it before as well). */
    static final int MAX_BYTES = 64 * 1024;

    private MealJson() {
    }

    // ---- reading -----------------------------------------------------------------------------

    static JsonObject object(byte[] body) {
        return read(() -> JsonRequests.object(body, MAX_BYTES));
    }

    /** A string member, {@code null} if absent or JSON null. */
    static String string(JsonObject json, String key) {
        return read(() -> JsonRequests.string(json, key));
    }

    /** A boolean member, {@code null} if absent or JSON null. */
    static Boolean bool(JsonObject json, String key) {
        return read(() -> JsonRequests.bool(json, key));
    }

    /** Reads with the SPI's {@link JsonRequests}; its errors become {@link MealPlanApiException}s. */
    private static <T> T read(java.util.function.Supplier<T> reader) {
        try {
            return reader.get();
        } catch (ApiError e) {
            throw MealPlanApiException.of(e);
        }
    }

    /** {@code {"de": "...", "en": "..."}} (English optional), or a plain string (German); {@code null} if absent. */
    static LocalizedName name(JsonObject json, String key) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        try {
            if (value instanceof JsonString string) {
                return LocalizedName.of(string.getString(), null);
            }
            if (value instanceof JsonObject object) {
                String de = string(object, "de");
                if (de == null) {
                    throw MealPlanApiException.invalid(key + ".de", "required");
                }
                return LocalizedName.of(de, string(object, "en"));
            }
        } catch (IllegalArgumentException e) {
            throw MealPlanApiException.invalid(key, e.getMessage());
        }
        throw MealPlanApiException.invalid(key, "must be an object {de, en}");
    }

    /** A list of strings, {@code null} if absent. */
    static List<String> strings(JsonObject json, String key) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonArray array && array.stream().allMatch(JsonString.class::isInstance)) {
            return array.getValuesAs(JsonString.class).stream().map(JsonString::getString).toList();
        }
        throw MealPlanApiException.invalid(key, "must be an array of strings");
    }

    // ---- writing -----------------------------------------------------------------------------

    static JsonObject name(LocalizedName name) {
        return Json.createObjectBuilder().add("de", name.de()).add("en", name.en()).build();
    }

    static JsonObject slot(MealSlot slot) {
        return Json.createObjectBuilder()
                .add("id", slot.id())
                .add("name", name(slot.name()))
                .add("sortOrder", slot.sortOrder())
                .add("active", slot.active())
                .build();
    }

    static JsonArray slots(Collection<MealSlot> slots) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        slots.forEach(s -> array.add(slot(s)));
        return array.build();
    }

    /** {@code {date, slotId, text, notes}} ({@code notes} null if none). */
    static JsonObject entry(MealEntry entry) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("date", entry.date().toString())
                .add("slotId", entry.slotId())
                .add("text", entry.text());
        if (entry.notes() == null) {
            json.addNull("notes");
        } else {
            json.add("notes", entry.notes());
        }
        return json.build();
    }

    static JsonArray entries(Collection<MealEntry> entries) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        entries.forEach(e -> array.add(entry(e)));
        return array.build();
    }

    /**
     * The week view: {@code {week, year, number, monday, sunday, previous, next, today, slots,
     * days: [{date, weekday, entries: {slotId: Entry}}]}}; {@code previous}/{@code next} are null at
     * the ends of the supported range.
     */
    static JsonObject week(WeekPlan plan, LocalDate today) {
        IsoWeek week = plan.week();
        JsonArrayBuilder days = Json.createArrayBuilder();
        for (WeekPlan.Day day : plan.days()) {
            JsonObjectBuilder entries = Json.createObjectBuilder();
            day.entries().forEach((slotId, entry) -> entries.add(slotId, entry(entry)));
            days.add(Json.createObjectBuilder()
                    .add("date", day.date().toString())
                    .add("weekday", day.date().getDayOfWeek().name().substring(0, 3))
                    .add("entries", entries));
        }
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("week", week.toString())
                .add("year", week.year())
                .add("number", week.week())
                .add("monday", week.monday().toString())
                .add("sunday", week.sunday().toString());
        addWeek(json, "previous", () -> week.previous());
        addWeek(json, "next", () -> week.next());
        return json.add("today", today.toString())
                .add("slots", slots(plan.slots()))
                .add("days", days)
                .build();
    }

    private static void addWeek(JsonObjectBuilder json, String key, java.util.function.Supplier<IsoWeek> week) {
        try {
            json.add(key, week.get().toString());
        } catch (RuntimeException e) {
            json.addNull(key); // beyond year 1..9999
        }
    }

    static JsonArray suggestions(List<MealSuggestion> suggestions) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (MealSuggestion s : suggestions) {
            array.add(Json.createObjectBuilder().add("text", s.text()).add("count", s.count())
                    .add("lastUsed", s.lastUsed().toString()));
        }
        return array.build();
    }

    static JsonArray conflicts(List<MealConflict> conflicts) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (MealConflict c : conflicts) {
            array.add(Json.createObjectBuilder()
                    .add("date", c.incoming().date().toString())
                    .add("slotId", c.incoming().slotId())
                    .add("incoming", entry(c.incoming()))
                    .add("existing", entry(c.existing())));
        }
        return array.build();
    }

    /** Counts plus the lists of a copy: {@code copied}, {@code overwritten}, {@code skippedConflicts} ... */
    static JsonObject copyResult(CopyResult result) {
        return Json.createObjectBuilder()
                .add("source", result.source().toString())
                .add("target", result.target().toString())
                .add("written", result.written())
                .add("copied", entries(result.copied()))
                .add("overwritten", conflicts(result.overwritten()))
                .add("skippedConflicts", conflicts(result.skippedConflicts()))
                .add("unchanged", entries(result.unchanged()))
                .add("skippedInactive", entries(result.skippedInactive()))
                .build();
    }
}
