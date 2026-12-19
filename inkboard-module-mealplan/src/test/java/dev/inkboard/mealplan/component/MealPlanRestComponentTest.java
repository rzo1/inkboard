package dev.inkboard.mealplan.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.mealplan.domain.MealSlotExistsException;
import dev.inkboard.mealplan.domain.MealSlotInUseException;
import dev.inkboard.mealplan.domain.MealSlotNotFoundException;
import dev.inkboard.mealplan.testsupport.Http;
import dev.inkboard.mealplan.testsupport.MealPlanComponentTestBase;
import dev.inkboard.mealplan.testsupport.MovableClock;
import dev.inkboard.mealplan.web.MealPlanApiException;
import dev.inkboard.mealplan.web.MealPlanExceptionMappers;
import dev.inkboard.mealplan.web.MealPlanResource;
import jakarta.inject.Inject;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The REST resource as a CDI bean in the container, called directly (no HTTP server in
 * ApplicationComposer on TomEE 11): request parsing, validation, JSON shapes, transactions and the
 * exception mappers. HTTP, auth and CSRF: {@code MealPlanIT} in inkboard-app.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class MealPlanRestComponentTest extends MealPlanComponentTestBase {

    @Inject
    private MealPlanResource api;

    @AfterEach
    void resetClock() {
        MovableClock.reset();
    }

    private static MealPlanApiException apiError(Runnable call) {
        Throwable thrown = catchThrowable(call::run);
        assertThat(thrown).isInstanceOf(MealPlanApiException.class);
        return (MealPlanApiException) thrown;
    }

    private static JsonObject mapped(MealPlanApiException e) {
        Response response = new MealPlanExceptionMappers.Api().toResponse(e);
        assertThat(response.getStatus()).isEqualTo(e.status());
        assertThat(response.getHeaderString("Cache-Control")).isEqualTo("no-store");
        return Http.object(response);
    }

    @Test
    void entriesAreCreatedReadChangedAndDeleted() {
        Response created = api.saveEntry("2026-12-07", "lunch",
                Http.body("{\"text\":\"  Käsespätzle   mit Röstzwiebeln \",\"notes\":\"Zwiebeln\\r\\nvorher schneiden\"}"));
        assertThat(created.getStatus()).isEqualTo(200);
        assertThat(created.getHeaderString("Cache-Control")).isEqualTo("no-store");
        JsonObject entry = Http.object(created);
        assertThat(entry.getString("date")).isEqualTo("2026-12-07");
        assertThat(entry.getString("slotId")).isEqualTo("lunch");
        assertThat(entry.getString("text")).isEqualTo("Käsespätzle mit Röstzwiebeln");
        assertThat(entry.getString("notes")).isEqualTo("Zwiebeln\nvorher schneiden");

        assertThat(Http.object(api.getEntry("2026-12-07", "lunch"))).isEqualTo(entry);

        JsonObject changed = Http.object(api.saveEntry("2026-12-07", "lunch", Http.body("{\"text\":\"Linsensuppe\"}")));
        assertThat(changed.getString("text")).isEqualTo("Linsensuppe");
        assertThat(changed.get("notes")).isEqualTo(JsonValue.NULL);

        assertThat(api.deleteEntry("2026-12-07", "lunch").getStatus()).isEqualTo(204);
        assertThat(apiError(() -> api.getEntry("2026-12-07", "lunch")).status()).isEqualTo(404);
        assertThat(apiError(() -> api.deleteEntry("2026-12-07", "lunch")).status()).isEqualTo(404);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "2026-12-07 | lunch     | {\"text\":\"   \"}               | text",
            "2026-12-07 | lunch     | {}                               | text",
            "2026-12-07 | lunch     | {\"text\":42}                    | text",
            "2026-12-07 | lunch     | {\"text\":\"a\\u0007b\"}          | text",
            "2026-12-07 | lunch     | {\"text\":\"ok\",\"notes\":7}     | notes",
            "2026-13-07 | lunch     | {\"text\":\"ok\"}                | date",
            "07.12.2026 | lunch     | {\"text\":\"ok\"}                | date",
            "+10000-01-01 | lunch   | {\"text\":\"ok\"}                | date",
            "-0001-12-31 | lunch    | {\"text\":\"ok\"}                | date",
            "0000-01-01 | lunch     | {\"text\":\"ok\"}                | date",
            "2026-12-07 | Lunch!    | {\"text\":\"ok\"}                | slotId",
            "2026-12-07 | brunch    | {\"text\":\"ok\"}                | slotId"})
    void invalidEntriesAre400WithTheField(String date, String slot, String body, String field) {
        MealPlanApiException e = apiError(() -> api.saveEntry(date, slot, Http.body(body)));

        assertThat(e.status()).isEqualTo(400);
        assertThat(e.code()).isEqualTo("validation_failed");
        assertThat(mapped(e).getJsonObject("fields").containsKey(field)).as(e.fields().toString()).isTrue();
    }

    /** If-None-Match: * = create-only: a cell filled meanwhile by another phone is not replaced but reported. */
    @Test
    void createOnlyNeverReplacesAnEntrySavedMeanwhile() {
        Response created = api.saveEntry("2026-12-10", "dinner", "*", Http.body("{\"text\":\"Pizza\"}"));
        assertThat(created.getStatus()).isEqualTo(200);
        assertThat(Http.object(created).getString("text")).isEqualTo("Pizza");
        try {
            MealPlanApiException e = apiError(() -> api.saveEntry("2026-12-10", "dinner", " * ",
                    Http.body("{\"text\":\"Flammkuchen\"}")));
            assertThat(e.status()).isEqualTo(409);
            JsonObject body = mapped(e);
            assertThat(body.getString("code")).isEqualTo("conflict");
            assertThat(body.getJsonObject("current").getString("text")).isEqualTo("Pizza");
            assertThat(Http.object(api.getEntry("2026-12-10", "dinner")).getString("text")).isEqualTo("Pizza");
            // without the precondition the save replaces (the user chose "overwrite")
            assertThat(Http.object(api.saveEntry("2026-12-10", "dinner", Http.body("{\"text\":\"Flammkuchen\"}")))
                    .getString("text")).isEqualTo("Flammkuchen");
            assertThat(apiError(() -> api.saveEntry("2026-12-10", "brunch", "*", Http.body("{\"text\":\"x\"}")))
                    .fields()).containsEntry("slotId", "unknown");
        } finally {
            api.deleteEntry("2026-12-10", "dinner");
        }
    }

    /**
     * The query flag createOnly=true is the same precondition as If-None-Match: * (the admin UI's API client sends
     * no custom headers); createOnly=false or absent replaces, any other value is 400 on the field.
     */
    @Test
    void theCreateOnlyQueryFlagNeverReplacesAnEntrySavedMeanwhile() {
        Response created = api.saveEntry("2026-12-11", "dinner", null, "true", Http.body("{\"text\":\"Pizza\"}"));
        assertThat(created.getStatus()).isEqualTo(200);
        try {
            MealPlanApiException e = apiError(() -> api.saveEntry("2026-12-11", "dinner", null, "true",
                    Http.body("{\"text\":\"Flammkuchen\"}")));
            assertThat(e.status()).isEqualTo(409);
            JsonObject body = mapped(e);
            assertThat(body.getString("code")).isEqualTo("conflict");
            assertThat(body.getJsonObject("current").getString("text")).isEqualTo("Pizza");
            assertThat(Http.object(api.getEntry("2026-12-11", "dinner")).getString("text")).isEqualTo("Pizza");

            assertThat(Http.object(api.saveEntry("2026-12-11", "dinner", null, "false",
                    Http.body("{\"text\":\"Flammkuchen\"}"))).getString("text")).isEqualTo("Flammkuchen");
            MealPlanApiException invalid = apiError(() -> api.saveEntry("2026-12-11", "dinner", null, "yes",
                    Http.body("{\"text\":\"Suppe\"}")));
            assertThat(invalid.status()).isEqualTo(400);
            assertThat(invalid.fields()).containsKey("createOnly");
            assertThat(Http.object(api.getEntry("2026-12-11", "dinner")).getString("text")).isEqualTo("Flammkuchen");
        } finally {
            api.deleteEntry("2026-12-11", "dinner");
        }
    }

    @Test
    void aTooLongTextIs400() {
        MealPlanApiException e = apiError(() -> api.saveEntry("2026-12-07", "lunch",
                Http.body("{\"text\":\"" + "ä".repeat(201) + "\"}")));
        assertThat(e.fields()).containsKey("text");
    }

    @Test
    void malformedJsonIs400InvalidJson() {
        MealPlanApiException e = apiError(() -> api.saveEntry("2026-12-07", "lunch", Http.body("{\"text\":")));
        assertThat(e.status()).isEqualTo(400);
        assertThat(mapped(e).getString("code")).isEqualTo("invalid_json");
        assertThat(apiError(() -> api.saveEntry("2026-12-07", "lunch", Http.body("[1]"))).code())
                .isEqualTo("invalid_json");
    }

    @Test
    void anInactiveSlotTakesNoNewEntriesButKeepsItsOld() {
        api.saveEntry("2026-12-08", "breakfast", Http.body("{\"text\":\"Müsli\"}"));
        api.updateSlot("breakfast", Http.body("{\"active\":false}"));
        try {
            MealPlanApiException e = apiError(() -> api.saveEntry("2026-12-09", "breakfast", Http.body("{\"text\":\"Brot\"}")));
            assertThat(e.fields()).containsEntry("slotId", "inactive");

            // the week view still shows the inactive slot because this week has an entry in it
            JsonObject week = Http.object(api.week("2026-W50", null));
            assertThat(week.getJsonArray("slots").getValuesAs(JsonObject.class))
                    .anySatisfy(s -> {
                        assertThat(s.getString("id")).isEqualTo("breakfast");
                        assertThat(s.getBoolean("active")).isFalse();
                    });
            // deleting a slot with entries is refused: 409 slot_in_use
            Throwable inUse = catchThrowable(() -> api.deleteSlot("breakfast"));
            assertThat(inUse).isInstanceOf(MealSlotInUseException.class);
            Response response = new MealPlanExceptionMappers.SlotInUse().toResponse((MealSlotInUseException) inUse);
            assertThat(response.getStatus()).isEqualTo(409);
            assertThat(Http.object(response).getString("code")).isEqualTo("slot_in_use");
        } finally {
            api.updateSlot("breakfast", Http.body("{\"active\":true}"));
            api.deleteEntry("2026-12-08", "breakfast");
        }
    }

    @Test
    void theWeekViewHasSevenDaysAndTheShownSlots() {
        api.saveEntry("2026-12-13", "dinner", Http.body("{\"text\":\"Brotzeit\"}"));

        JsonObject week = Http.object(api.week("2026-W50", "Europe/Berlin"));

        assertThat(week.getString("week")).isEqualTo("2026-W50");
        assertThat(week.getInt("year")).isEqualTo(2026);
        assertThat(week.getInt("number")).isEqualTo(50);
        assertThat(week.getString("monday")).isEqualTo("2026-12-07");
        assertThat(week.getString("sunday")).isEqualTo("2026-12-13");
        assertThat(week.getString("previous")).isEqualTo("2026-W49");
        assertThat(week.getString("next")).isEqualTo("2026-W51");
        assertThat(week.getString("today")).isEqualTo("2026-12-09");
        assertThat(week.getJsonArray("slots").getValuesAs(JsonObject.class)).extracting(s -> s.getString("id"))
                .containsExactly("breakfast", "lunch", "dinner");
        JsonArray days = week.getJsonArray("days");
        assertThat(days).hasSize(7);
        assertThat(days.getJsonObject(0).getString("weekday")).isEqualTo("MON");
        JsonObject sunday = days.getJsonObject(6);
        assertThat(sunday.getString("date")).isEqualTo("2026-12-13");
        assertThat(sunday.getJsonObject("entries").getJsonObject("dinner").getString("text")).isEqualTo("Brotzeit");
        api.deleteEntry("2026-12-13", "dinner");
    }

    @Test
    void weekIdsAcrossNewYearAndInvalidOnes() {
        JsonObject w53 = Http.object(api.week("2026-W53", null));
        assertThat(w53.getString("monday")).isEqualTo("2026-12-28");
        assertThat(w53.getString("sunday")).isEqualTo("2027-01-03");
        assertThat(w53.getString("next")).isEqualTo("2027-W01");

        assertThat(apiError(() -> api.week("2025-W53", null)).fields()).containsKey("week");
        assertThat(apiError(() -> api.week("2026-50", null)).fields()).containsKey("week");
        assertThat(apiError(() -> api.week("2026-W50", "Mars/Olympus")).fields()).containsKey("zone");
        assertThat(apiError(() -> api.week("2026-W50", "+01:00")).fields()).containsKey("zone");
    }

    /** "Today" and the current week in the given zone (default Europe/Berlin), never the server's zone. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // Sunday 23:59:59 in Berlin is still week 50 ...
            "2026-12-13T22:59:59Z |               | 2026-W50 | 2026-12-13",
            // ... Monday 00:00 in Berlin is week 51, while in UTC it is still Sunday
            "2026-12-13T23:00:00Z |               | 2026-W51 | 2026-12-14",
            "2026-12-13T23:00:00Z | UTC           | 2026-W50 | 2026-12-13",
            "2026-12-13T23:00:00Z | Europe/Berlin | 2026-W51 | 2026-12-14",
            // spring forward (Sunday 29 March 2026, 02:00 -> 03:00): Monday starts at 22:00 UTC
            "2026-03-29T21:59:59Z |               | 2026-W13 | 2026-03-29",
            "2026-03-29T22:00:00Z |               | 2026-W14 | 2026-03-30",
            // fall back (Sunday 25 October 2026, 03:00 -> 02:00): Monday starts at 23:00 UTC
            "2026-10-25T22:59:59Z |               | 2026-W43 | 2026-10-25",
            "2026-10-25T23:00:00Z |               | 2026-W44 | 2026-10-26"})
    void theCurrentWeekFollowsTheZone(String instant, String zone, String week, String today) {
        MovableClock.set(Instant.parse(instant));

        JsonObject current = Http.object(api.currentWeek(zone));

        assertThat(current.getString("week")).isEqualTo(week);
        assertThat(current.getString("today")).isEqualTo(today);
    }

    @Test
    void slotsCanBeCreatedRenamedReorderedAndDeleted() {
        Response created = api.createSlot(Http.body("{\"name\":{\"de\":\"Kaffee & Kuchen\",\"en\":\"Coffee\"}}"));
        assertThat(created.getStatus()).isEqualTo(201);
        JsonObject slot = Http.object(created);
        assertThat(slot.getString("id")).isEqualTo("kaffee-kuchen");
        assertThat(slot.getJsonObject("name").getString("en")).isEqualTo("Coffee");
        assertThat(slot.getBoolean("active")).isTrue();

        Throwable exists = catchThrowable(() -> api.createSlot(Http.body("{\"id\":\"kaffee-kuchen\",\"name\":\"Kuchen\"}")));
        assertThat(exists).isInstanceOf(MealSlotExistsException.class);
        assertThat(new MealPlanExceptionMappers.SlotExists().toResponse((MealSlotExistsException) exists).getStatus())
                .isEqualTo(409);
        assertThat(apiError(() -> api.createSlot(Http.body("{\"id\":\"Kuchen!\",\"name\":\"Kuchen\"}"))).fields())
                .containsKey("id");
        assertThat(apiError(() -> api.createSlot(Http.body("{\"name\":{\"en\":\"Cake\"}}"))).fields())
                .containsKey("name.de");

        JsonObject renamed = Http.object(api.updateSlot("kaffee-kuchen", Http.body("{\"name\":{\"de\":\"Vesper\"}}")));
        assertThat(renamed.getJsonObject("name").getString("de")).isEqualTo("Vesper");
        assertThat(renamed.getJsonObject("name").getString("en")).isEqualTo("Vesper");

        JsonArray reordered = Http.array(api.reorderSlots(
                Http.body("{\"ids\":[\"kaffee-kuchen\",\"breakfast\",\"lunch\",\"dinner\"]}")));
        assertThat(reordered.getValuesAs(JsonObject.class)).extracting(s -> s.getString("id"))
                .containsExactly("kaffee-kuchen", "breakfast", "lunch", "dinner");
        assertThat(apiError(() -> api.reorderSlots(Http.body("{\"ids\":[\"lunch\"]}"))).fields()).containsKey("ids");

        assertThat(api.deleteSlot("kaffee-kuchen").getStatus()).isEqualTo(204);
        Throwable gone = catchThrowable(() -> api.deleteSlot("kaffee-kuchen"));
        assertThat(gone).isInstanceOf(MealSlotNotFoundException.class);
        assertThat(new MealPlanExceptionMappers.SlotNotFound().toResponse((MealSlotNotFoundException) gone).getStatus())
                .isEqualTo(404);
        api.reorderSlots(Http.body("{\"ids\":[\"breakfast\",\"lunch\",\"dinner\"]}"));
    }

    @Test
    void suggestionsComeFromPastMealsUmlautInsensitive() {
        api.saveEntry("2026-11-02", "lunch", Http.body("{\"text\":\"Käsespätzle\"}"));
        api.saveEntry("2026-11-09", "lunch", Http.body("{\"text\":\"Käsespätzle\"}"));
        api.saveEntry("2026-11-10", "dinner", Http.body("{\"text\":\"Kartoffelsuppe\"}"));

        JsonArray suggestions = Http.array(api.suggestions("kaese", null));

        assertThat(suggestions).hasSize(1);
        assertThat(suggestions.getJsonObject(0).getString("text")).isEqualTo("Käsespätzle");
        assertThat(suggestions.getJsonObject(0).getInt("count")).isEqualTo(2);
        assertThat(suggestions.getJsonObject(0).getString("lastUsed")).isEqualTo("2026-11-09");
        assertThat(Http.array(api.suggestions("k", "1"))).hasSize(1);
        assertThat(apiError(() -> api.suggestions("k", "0")).fields()).containsKey("limit");
        assertThat(apiError(() -> api.suggestions("x".repeat(201), null)).fields()).containsKey("q");
    }

    @Test
    void copyValidatesItsParameters() {
        assertThat(apiError(() -> api.copyWeek("2026-W50", Http.body("{\"policy\":\"merge\"}"))).fields())
                .containsKey("policy");
        assertThat(apiError(() -> api.copyWeek("2026-W50", Http.body("{\"from\":\"2026-W50\"}"))).fields())
                .containsKey("from");
        assertThat(apiError(() -> api.copyWeek("2026-W99", Http.body("{}"))).fields()).containsKey("week");
    }
}
