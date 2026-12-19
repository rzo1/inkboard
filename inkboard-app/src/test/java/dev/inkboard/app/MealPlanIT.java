package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import java.io.StringReader;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * M4 acceptance over HTTP against the packaged WAR: the meal plan API behind the admin session and
 * CSRF, meals created, edited and deleted, the week view, autocomplete, copying a week (409 on a
 * conflict, through the module's own exception mapper), and the widget {@code mealplan.week} on a
 * page rendered by the Kindle endpoint. Uses weeks in 2030 so that the server's real clock does not matter.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MealPlanIT {

    private static final String NEW_PASSWORD = "a-meal-plan-password";
    private static final String BASE = "/api/admin/mealplan";

    private static EmbeddedInkboard server;
    private static ApiClient admin;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = server.client();
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    private static JsonObject body(String json) {
        return Json.createReader(new StringReader(json)).readObject();
    }

    private static JsonArray array(HttpResponse<String> response) {
        return Json.createReader(new StringReader(response.body())).readArray();
    }

    @Test
    @Order(1)
    void theMealPlanApiNeedsASessionAndCsrf() throws Exception {
        HttpResponse<String> anonymous = admin.get(BASE + "/slots");
        assertThat(anonymous.statusCode()).isEqualTo(401);

        assertThat(admin.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD).statusCode()).isEqualTo(200);
        HttpResponse<String> changed = admin.changePassword(EmbeddedInkboard.BOOTSTRAP_PASSWORD, NEW_PASSWORD);
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);

        HttpResponse<String> withoutCsrf = admin.postWithoutCsrf(BASE + "/weeks/2030-W11/copy", body("{}"));
        assertThat(withoutCsrf.statusCode()).isEqualTo(403);
        assertThat(ApiClient.json(withoutCsrf).getString("code")).isEqualTo("csrf_invalid");
    }

    @Test
    @Order(2)
    void theDefaultSlotsAreSeeded() throws Exception {
        HttpResponse<String> response = admin.get(BASE + "/slots");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonArray slots = array(response);
        assertThat(slots.stream().map(s -> s.asJsonObject().getString("id")).toList())
                .containsExactly("breakfast", "lunch", "dinner");
        JsonObject breakfast = slots.getJsonObject(0);
        assertThat(breakfast.getJsonObject("name").getString("de")).isEqualTo("Frühstück");
        assertThat(breakfast.getJsonObject("name").getString("en")).isEqualTo("Breakfast");
    }

    @Test
    @Order(10)
    void createEditAndDeleteAMeal() throws Exception {
        String path = BASE + "/entries/2030-03-05/dinner";
        assertThat(admin.get(path).statusCode()).isEqualTo(404);

        HttpResponse<String> created = admin.put(path, body("{\"text\":\"  Käsespätzle  \",\"notes\":\"mit Röstzwiebeln\"}"));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        assertThat(ApiClient.json(created).getString("text")).isEqualTo("Käsespätzle");
        assertThat(ApiClient.json(admin.get(path)).getString("notes")).isEqualTo("mit Röstzwiebeln");

        HttpResponse<String> edited = admin.put(path, body("{\"text\":\"Maultaschen in Brühe\"}"));
        assertThat(edited.statusCode()).as(edited.body()).isEqualTo(200);
        JsonObject read = ApiClient.json(admin.get(path));
        assertThat(read.getString("text")).isEqualTo("Maultaschen in Brühe");
        assertThat(read.isNull("notes")).isTrue();

        assertThat(admin.delete(path).statusCode()).isEqualTo(204);
        assertThat(admin.get(path).statusCode()).isEqualTo(404);
        HttpResponse<String> again = admin.delete(path);
        assertThat(again.statusCode()).isEqualTo(404);
        assertThat(ApiClient.json(again).getString("code")).isEqualTo("not_found");
    }

    @Test
    @Order(12)
    void createOnlyReportsAMealSavedMeanwhile() throws Exception {
        String path = BASE + "/entries/2030-03-08/breakfast";
        HttpResponse<String> first = admin.put(path, body("{\"text\":\"Porridge\"}"), "If-None-Match", "*");
        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);

        HttpResponse<String> second = admin.put(path, body("{\"text\":\"Müsli\"}"), "If-None-Match", "*");
        assertThat(second.statusCode()).as(second.body()).isEqualTo(409);
        assertThat(ApiClient.json(second).getString("code")).isEqualTo("conflict");
        assertThat(ApiClient.json(second).getJsonObject("current").getString("text")).isEqualTo("Porridge");
        assertThat(admin.delete(path).statusCode()).isEqualTo(204);

        // the same precondition as a query flag (the admin UI's API client sends no custom headers)
        HttpResponse<String> flagged = admin.put(path + "?createOnly=true", body("{\"text\":\"Granola\"}"));
        assertThat(flagged.statusCode()).as(flagged.body()).isEqualTo(200);
        HttpResponse<String> flaggedAgain = admin.put(path + "?createOnly=true", body("{\"text\":\"Toast\"}"));
        assertThat(flaggedAgain.statusCode()).as(flaggedAgain.body()).isEqualTo(409);
        assertThat(ApiClient.json(flaggedAgain).getJsonObject("current").getString("text")).isEqualTo("Granola");
        assertThat(admin.put(path + "?createOnly=maybe", body("{\"text\":\"Toast\"}")).statusCode()).isEqualTo(400);
        assertThat(admin.delete(path).statusCode()).isEqualTo(204);

        HttpResponse<String> farFuture = admin.put(BASE + "/entries/+10000-01-01/lunch", body("{\"text\":\"x\"}"));
        assertThat(farFuture.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(farFuture).getJsonObject("fields").keySet()).contains("date");
    }

    @Test
    @Order(11)
    void invalidMealsAreRejectedWithFieldDetails() throws Exception {
        HttpResponse<String> unknownSlot = admin.put(BASE + "/entries/2030-03-05/brunch", body("{\"text\":\"x\"}"));
        assertThat(unknownSlot.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(unknownSlot).getJsonObject("fields").getString("slotId")).isEqualTo("unknown");

        HttpResponse<String> blank = admin.put(BASE + "/entries/2030-03-05/lunch", body("{\"text\":\"   \"}"));
        assertThat(blank.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(blank).getJsonObject("fields").keySet()).contains("text");

        HttpResponse<String> badDate = admin.put(BASE + "/entries/2030-02-30/lunch", body("{\"text\":\"x\"}"));
        assertThat(badDate.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(badDate).getJsonObject("fields").keySet()).contains("date");
    }

    @Test
    @Order(20)
    void theWeekViewAndTheAutocomplete() throws Exception {
        admin.put(BASE + "/entries/2030-03-04/lunch", body("{\"text\":\"Gemüselasagne\"}"));
        admin.put(BASE + "/entries/2030-03-06/dinner", body("{\"text\":\"Flammkuchen mit Lauch\"}"));
        admin.put(BASE + "/entries/2030-03-07/dinner", body("{\"text\":\"Flammkuchen mit Lauch\"}"));

        HttpResponse<String> response = admin.get(BASE + "/weeks/2030-W10");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonObject week = ApiClient.json(response);
        assertThat(week.getString("week")).isEqualTo("2030-W10");
        assertThat(week.getString("monday")).isEqualTo("2030-03-04");
        assertThat(week.getString("sunday")).isEqualTo("2030-03-10");
        assertThat(week.getString("previous")).isEqualTo("2030-W09");
        assertThat(week.getString("next")).isEqualTo("2030-W11");
        JsonArray days = week.getJsonArray("days");
        assertThat(days).hasSize(7);
        assertThat(days.getJsonObject(0).getJsonObject("entries").getJsonObject("lunch").getString("text"))
                .isEqualTo("Gemüselasagne");
        assertThat(days.getJsonObject(5).getJsonObject("entries")).isEmpty();

        HttpResponse<String> suggestions = admin.get(BASE + "/suggestions?q="
                + URLEncoder.encode("flamm", StandardCharsets.UTF_8));
        assertThat(suggestions.statusCode()).as(suggestions.body()).isEqualTo(200);
        assertThat(suggestions.body()).contains("Flammkuchen mit Lauch");

        assertThat(admin.get(BASE + "/weeks/current").statusCode()).isEqualTo(200);
        assertThat(admin.get(BASE + "/weeks/2030-W99").statusCode()).isEqualTo(400);
    }

    @Test
    @Order(30)
    void copyingAWeekIntoConflictsGives409AndOverwriteResolvesIt() throws Exception {
        admin.put(BASE + "/entries/2030-03-11/lunch", body("{\"text\":\"Pizza\"}"));

        HttpResponse<String> conflict = admin.post(BASE + "/weeks/2030-W11/copy", body("{}"));
        assertThat(conflict.statusCode()).as(conflict.body()).isEqualTo(409);
        JsonObject error = ApiClient.json(conflict);
        assertThat(error.getString("code")).isEqualTo("conflict");
        JsonObject first = error.getJsonObject("current").getJsonArray("conflicts").getJsonObject(0);
        assertThat(first.getString("date")).isEqualTo("2030-03-11");
        assertThat(first.getJsonObject("existing").getString("text")).isEqualTo("Pizza");
        assertThat(first.getJsonObject("incoming").getString("text")).isEqualTo("Gemüselasagne");
        // the failed copy wrote nothing (the transaction rolled back)
        assertThat(admin.get(BASE + "/entries/2030-03-13/dinner").statusCode()).isEqualTo(404);

        HttpResponse<String> overwritten = admin.post(BASE + "/weeks/2030-W11/copy",
                body("{\"from\":\"2030-W10\",\"policy\":\"overwrite\"}"));
        assertThat(overwritten.statusCode()).as(overwritten.body()).isEqualTo(200);
        assertThat(ApiClient.json(overwritten).getInt("written")).isEqualTo(3);
        assertThat(ApiClient.json(admin.get(BASE + "/entries/2030-03-11/lunch")).getString("text"))
                .isEqualTo("Gemüselasagne");
        assertThat(ApiClient.json(admin.get(BASE + "/entries/2030-03-13/dinner")).getString("text"))
                .isEqualTo("Flammkuchen mit Lauch");
    }

    @Test
    @Order(40)
    void slotsCanBeAddedAndAnUsedSlotCannotBeDeleted() throws Exception {
        HttpResponse<String> created = admin.post(BASE + "/slots", body("{\"name\":{\"de\":\"Kaffee & Kuchen\",\"en\":\"Coffee\"}}"));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = ApiClient.json(created).getString("id");
        assertThat(id).isEqualTo("kaffee-kuchen");
        assertThat(admin.post(BASE + "/slots", body("{\"id\":\"kaffee-kuchen\",\"name\":\"X\"}")).statusCode())
                .isEqualTo(409);

        HttpResponse<String> inUse = admin.delete(BASE + "/slots/lunch");
        assertThat(inUse.statusCode()).isEqualTo(409);
        assertThat(ApiClient.json(inUse).getString("code")).isEqualTo("slot_in_use");
        assertThat(admin.delete(BASE + "/slots/" + id).statusCode()).isEqualTo(204);
        assertThat(admin.delete(BASE + "/slots/" + id).statusCode()).isEqualTo(404);
    }

    @Test
    @Order(50)
    void theWidgetRendersOnTheKindleImage() throws Exception {
        JsonArray widgetTypes = Json.createReader(new StringReader(admin.get("/api/admin/widget-types").body()))
                .readArray();
        JsonObject meal = widgetTypes.stream().map(JsonValue::asJsonObject)
                .filter(w -> w.getString("id").equals("mealplan.week")).findFirst().orElseThrow();
        assertThat(meal.getString("module")).isEqualTo("mealplan");
        assertThat(meal.getJsonObject("name").getString("de")).isEqualTo("Essensplan (Woche)");
        assertThat(meal.getJsonObject("configSchema").getJsonArray("fields").getJsonObject(0).getJsonArray("options")
                .stream().map(o -> o.asJsonObject().getString("value")).toList())
                .containsExactly("breakfast", "lunch", "dinner");

        JsonObject target = ApiClient.json(admin.post("/api/admin/targets", body("{\"name\":\"Küche\"}")));
        String targetId = target.getString("id");
        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", body(
                "{\"name\":\"Essen\",\"widgets\":[{\"type\":\"mealplan.week\",\"x\":0,\"y\":0,\"w\":12,\"h\":8,"
                        + "\"config\":{\"hideEmptyDays\":true,\"slots\":[\"lunch\",\"dinner\"]}}]}"));
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
        String pageId = ApiClient.json(page).getString("id");
        JsonObject layout = ApiClient.json(admin.get("/api/admin/targets/" + targetId + "/pages/" + pageId + "/layout"));
        JsonObject config = layout.getJsonArray("widgets").getJsonObject(0).getJsonObject("config");
        assertThat(config.getBoolean("hideEmptyDays")).isTrue();
        assertThat(config.getString("range")).isEqualTo("current-week");

        HttpResponse<byte[]> image = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(target.getString("accessToken"), StandardCharsets.UTF_8));
        assertThat(image.statusCode()).isEqualTo(200);
        AcceptanceIT.assertKindlePng(image.body(), 1072, 1448);
        assertThat(PngInfo.of(image.body()).grays()).as("the table has more than black and white").hasSizeGreaterThan(2);

        HttpResponse<byte[]> preview = admin.postBytes("/api/admin/targets/" + targetId + "/widget-preview.png",
                body("{\"type\":\"mealplan.week\",\"w\":6,\"h\":6,\"config\":{\"style\":\"list\"}}"));
        assertThat(preview.statusCode()).isEqualTo(200);
        assertThat(PngInfo.of(preview.body()).grays()).hasSizeLessThanOrEqualTo(16);
        assertThat(server.output()).doesNotContain("of type mealplan.week failed to render");
    }
}
