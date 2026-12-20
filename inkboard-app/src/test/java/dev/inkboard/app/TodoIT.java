package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import java.io.StringReader;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * M6 end to end against the packaged WAR: todos of two persons and the shared list are created, checked
 * off, reordered and deleted over HTTP (session, CSRF, If-Match); the {@code todo.list} widget on a
 * Kindle page shows only the selected person's open todos; deleting the persons handles their todos as
 * chosen (shared / delete).
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TodoIT {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String annaId;
    private static String benId;
    private static String targetId;
    private static String token;
    private static String annaOverdue;
    private static String annaToday;
    private static String benTodo;
    private static String sharedTodo;
    /** A fixed render time for deterministic widget previews: tomorrow noon. */
    private static final String AT = ZonedDateTime.now(BERLIN).toLocalDate().plusDays(1).atTime(12, 0)
            .atZone(BERLIN).toInstant().toString();

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = PersonsIT.loggedIn(server);
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    private static JsonArray array(HttpResponse<String> response) {
        return Json.createReader(new StringReader(response.body())).readArray();
    }

    private static JsonObject todo(String personId, String title, LocalDate due, String priority) {
        JsonObjectBuilder json = Json.createObjectBuilder().add("title", title)
                .add("personId", personId == null ? JsonValue.NULL : Json.createValue(personId));
        if (due != null) {
            json.add("due", Json.createObjectBuilder().add("date", due.toString()));
        }
        if (priority != null) {
            json.add("priority", priority);
        }
        return json.build();
    }

    private static String create(JsonObject body) throws Exception {
        HttpResponse<String> response = admin.post("/api/admin/todos", body);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        assertThat(response.headers().firstValue("ETag")).contains("\"0\"");
        return ApiClient.json(response).getString("id");
    }

    /** The todo widget alone, filtered to Anna, rendered at {@link #AT}. */
    private static byte[] annaWidget() throws Exception {
        HttpResponse<byte[]> png = admin.postBytes("/api/admin/targets/" + targetId + "/widget-preview.png?at=" + AT,
                Json.createObjectBuilder().add("type", "todo.list").add("w", 6).add("h", 6)
                        .add("config", Json.createObjectBuilder()
                                .add("persons", Json.createArrayBuilder().add(annaId)).add("includeShared", false))
                        .build());
        assertThat(png.statusCode()).isEqualTo(200);
        return png.body();
    }

    @Test
    @Order(1)
    void personsAndATargetWithATodoPage() throws Exception {
        annaId = ApiClient.json(admin.post("/api/admin/persons", Json.createObjectBuilder().add("name", "Anna").build()))
                .getString("id");
        benId = ApiClient.json(admin.post("/api/admin/persons", Json.createObjectBuilder().add("name", "Ben").build()))
                .getString("id");
        JsonObject target = ApiClient.json(admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Küche").build()));
        targetId = target.getString("id");
        token = target.getString("accessToken");
        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Aufgaben")
                .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("type", "todo.list").add("x", 0).add("y", 0).add("w", 12).add("h", 10)
                        .add("config", Json.createObjectBuilder().add("persons", Json.createArrayBuilder().add(annaId))
                                .add("includeShared", false).add("done", "recent"))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);

        JsonArray types = array(admin.get("/api/admin/widget-types"));
        assertThat(types.toString()).contains("\"id\":\"todo.list\"", "\"type\":\"multi-person\"");
    }

    @Test
    @Order(2)
    void todosForTwoPersonsAndTheSharedListAreCreated() throws Exception {
        byte[] empty = annaWidget();
        LocalDate today = LocalDate.now(BERLIN);
        annaOverdue = create(todo(annaId, "Zahnarzttermin für Ben vereinbaren", today.minusDays(3), "high"));

        byte[] withOverdue = annaWidget();
        assertThat(Arrays.equals(empty, withOverdue)).as("Anna's todo appears").isFalse();

        benTodo = create(todo(benId, "Fahrradschloss reparieren", today, null));
        sharedTodo = create(todo(null, "Einkaufen: Milch, Brötchen, Äpfel", null, null));
        assertThat(annaWidget()).as("Ben's and shared todos are not in Anna's widget").isEqualTo(withOverdue);

        annaToday = create(todo(annaId, "Bücherei: Bücher zurückgeben", today.plusDays(1), null));
        assertThat(Arrays.equals(withOverdue, annaWidget())).isFalse();

        JsonArray lists = array(admin.get("/api/admin/todos/lists"));
        assertThat(lists).hasSize(3);
        assertThat(lists.getJsonObject(0).getString("personId")).isEqualTo(annaId);
        assertThat(lists.getJsonObject(0).getJsonArray("items")).extracting(v -> v.asJsonObject().getString("title"))
                .containsExactly("Zahnarzttermin für Ben vereinbaren", "Bücherei: Bücher zurückgeben");
        assertThat(lists.getJsonObject(2).isNull("personId")).isTrue();
        assertThat(array(admin.get("/api/admin/todos?person=" + benId))).singleElement()
                .satisfies(v -> assertThat(v.asJsonObject().getString("title")).isEqualTo("Fahrradschloss reparieren"));

        // the Kindle gets the page with the widget
        HttpResponse<byte[]> image = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8));
        assertThat(image.statusCode()).isEqualTo(200);
        PngInfo info = PngInfo.of(image.body());
        assertThat(info.width()).isEqualTo(1072);
        assertThat(info.grays()).hasSizeLessThanOrEqualTo(16).contains(0, 255);
    }

    @Test
    @Order(3)
    void checkOffWithIfMatchAndAStaleVersionGets409() throws Exception {
        JsonObject body = Json.createObjectBuilder().add("done", true).build();
        HttpResponse<String> missing = admin.send("PUT", "/api/admin/todos/" + benTodo + "/done", body);
        assertThat(missing.statusCode()).isEqualTo(428);

        HttpResponse<String> done = admin.send("PUT", "/api/admin/todos/" + benTodo + "/done", body, "If-Match", "\"0\"");
        assertThat(done.statusCode()).as(done.body()).isEqualTo(200);
        assertThat(ApiClient.json(done).getBoolean("done")).isTrue();
        assertThat(ApiClient.json(done).isNull("doneAt")).isFalse();
        assertThat(done.headers().firstValue("ETag")).contains("\"1\"");

        HttpResponse<String> stale = admin.send("PUT", "/api/admin/todos/" + benTodo, todo(benId, "Fahrrad", null, null),
                "If-Match", "\"0\"");
        assertThat(stale.statusCode()).isEqualTo(409);
        JsonObject error = ApiClient.json(stale);
        assertThat(error.getString("code")).isEqualTo("conflict");
        assertThat(error.getJsonObject("current").getBoolean("done")).isTrue();
        assertThat(error.getJsonObject("current").getInt("version")).isEqualTo(1);

        // Anna checks off her overdue todo; the widget then shows it struck through (recently done)
        byte[] before = annaWidget();
        assertThat(admin.send("PUT", "/api/admin/todos/" + annaOverdue + "/done", body, "If-Match", "\"0\"")
                .statusCode()).isEqualTo(200);
        assertThat(Arrays.equals(before, annaWidget())).isFalse();
    }

    @Test
    @Order(4)
    void reorderAndEdit() throws Exception {
        HttpResponse<String> moved = admin.send("PUT", "/api/admin/todos/" + annaToday + "/position",
                Json.createObjectBuilder().add("move", "before").add("anchorId", annaOverdue).build(), "If-Match", "\"0\"");
        assertThat(moved.statusCode()).as(moved.body()).isEqualTo(200);
        assertThat(ApiClient.json(moved).getJsonArray("items")).extracting(v -> v.asJsonObject().getString("id"))
                .containsExactly(annaToday, annaOverdue);
        assertThat(ApiClient.json(moved).getJsonObject("item").getInt("version")).as("moves keep the version").isZero();

        HttpResponse<String> edited = admin.send("PUT", "/api/admin/todos/" + annaToday,
                todo(annaId, "Bücherei: Bücher zurückgeben (Ausweis!)", LocalDate.now(BERLIN), "high"), "If-Match", "\"0\"");
        assertThat(edited.statusCode()).as(edited.body()).isEqualTo(200);
        assertThat(ApiClient.json(edited).getString("priority")).isEqualTo("high");

        HttpResponse<String> invalid = admin.post("/api/admin/todos", Json.createObjectBuilder().add("title", " ").build());
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(invalid).getJsonObject("fields").containsKey("title")).isTrue();
        assertThat(admin.postWithoutCsrf("/api/admin/todos", todo(null, "x", null, null)).statusCode()).isEqualTo(403);
        assertThat(server.client().get("/api/admin/todos").statusCode()).isEqualTo(401);
    }

    @Test
    @Order(5)
    void deleteWithIfMatch() throws Exception {
        assertThat(admin.send("DELETE", "/api/admin/todos/" + sharedTodo, null, "If-Match", "\"5\"").statusCode())
                .isEqualTo(409);
        assertThat(admin.send("DELETE", "/api/admin/todos/" + sharedTodo, null, "If-Match", "\"0\"").statusCode())
                .isEqualTo(204);
        assertThat(admin.get("/api/admin/todos/" + sharedTodo).statusCode()).isEqualTo(404);
        assertThat(admin.send("DELETE", "/api/admin/todos/" + sharedTodo, null, "If-Match", "\"0\"").statusCode())
                .as("deleting again is harmless").isEqualTo(204);

        // the admin UI sends the version as a query parameter: its API client sets no custom headers
        String viaQuery = create(todo(null, "Batterien kaufen", null, null));
        assertThat(admin.delete("/api/admin/todos/" + viaQuery + "?version=3").statusCode()).isEqualTo(409);
        assertThat(admin.delete("/api/admin/todos/" + viaQuery + "?version=x").statusCode()).isEqualTo(400);
        assertThat(admin.delete("/api/admin/todos/" + viaQuery).statusCode()).as("no version at all").isEqualTo(428);
        assertThat(admin.delete("/api/admin/todos/" + viaQuery + "?version=0").statusCode()).isEqualTo(204);
        assertThat(admin.get("/api/admin/todos/" + viaQuery).statusCode()).isEqualTo(404);
    }

    @Test
    @Order(6)
    void deletingThePersonsHandlesTheirTodosAsChosen() throws Exception {
        JsonObject usage = ApiClient.json(admin.get("/api/admin/persons/" + annaId + "/usage"));
        assertThat(usage.getJsonArray("usage").toString()).contains("\"module\":\"todo\"", "\"count\":2");

        assertThat(admin.delete("/api/admin/persons/" + annaId + "?items=shared").statusCode()).isEqualTo(204);
        JsonArray shared = array(admin.get("/api/admin/todos?person=shared"));
        assertThat(shared).extracting(v -> v.asJsonObject().getString("id")).containsExactly(annaToday, annaOverdue);
        assertThat(shared.getJsonObject(1).getBoolean("done")).isTrue();

        assertThat(admin.delete("/api/admin/persons/" + benId + "?items=delete").statusCode()).isEqualTo(204);
        assertThat(admin.get("/api/admin/todos/" + benTodo).statusCode()).isEqualTo(404);
        assertThat(array(admin.get("/api/admin/todos"))).hasSize(2);

        // the page still renders (the widget's person no longer exists: it shows nothing, no error)
        HttpResponse<byte[]> image = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8));
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(server.output()).doesNotContain("Todo widget cannot read");
    }

    @Test
    @Order(7)
    void thePwaHasTheTodoSection() throws Exception {
        assertThat(server.get("/ui/sections/todos.js").statusCode()).isEqualTo(200);
        assertThat(server.get("/ui/messages/common.de.json").body()).contains("\"nav.todos\": \"Aufgaben\"");
    }
}
