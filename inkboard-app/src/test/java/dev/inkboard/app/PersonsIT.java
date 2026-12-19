package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import java.io.StringReader;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/** M2: the persons API over HTTP against the packaged WAR (CRUD, markers, order, deletion). */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PersonsIT {

    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String annaId;
    private static String benId;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = loggedIn(server);
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    /** Logs in with the bootstrap password and sets a new one (forced on first login). */
    static ApiClient loggedIn(EmbeddedInkboard server) throws Exception {
        ApiClient client = server.client();
        assertThat(client.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD).statusCode()).isEqualTo(200);
        HttpResponse<String> changed = client.changePassword(EmbeddedInkboard.BOOTSTRAP_PASSWORD,
                "an-e2e-password-for-m2");
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        return client;
    }

    static JsonArray array(HttpResponse<String> response) {
        return Json.createReader(new StringReader(response.body())).readArray();
    }

    @Test
    @Order(1)
    void personsAreCreatedWithDistinctSuggestedMarkers() throws Exception {
        assertThat(array(admin.get("/api/admin/persons"))).isEmpty();
        JsonObject suggestion = ApiClient.json(admin.get("/api/admin/persons/markers/suggestion"));
        assertThat(suggestion.getInt("tone")).isEqualTo(3);
        assertThat(suggestion.getString("style")).isEqualTo("solid");

        HttpResponse<String> anna = admin.post("/api/admin/persons", Json.createObjectBuilder()
                .add("name", "Anna Müller").build());
        HttpResponse<String> ben = admin.post("/api/admin/persons", Json.createObjectBuilder()
                .add("name", "Ben").add("shortLabel", "BE").build());

        assertThat(anna.statusCode()).as(anna.body()).isEqualTo(201);
        assertThat(ben.statusCode()).as(ben.body()).isEqualTo(201);
        JsonObject a = ApiClient.json(anna);
        JsonObject b = ApiClient.json(ben);
        annaId = a.getString("id");
        benId = b.getString("id");
        assertThat(a.getString("shortLabel")).isEqualTo("AN");
        assertThat(a.getJsonObject("marker").toString()).isEqualTo("{\"tone\":3,\"style\":\"solid\"}");
        assertThat(b.getJsonObject("marker").getInt("tone")).isEqualTo(9);
        assertThat(a.getBoolean("active")).isTrue();
        assertThat(array(admin.get("/api/admin/persons"))).hasSize(2);
    }

    @Test
    @Order(2)
    void invalidOrIndistinguishablePersonsAreRejected() throws Exception {
        HttpResponse<String> similar = admin.post("/api/admin/persons", Json.createObjectBuilder()
                .add("name", "Clara").add("marker", Json.createObjectBuilder().add("tone", 3).add("style", "solid"))
                .build());
        assertThat(similar.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(similar).getJsonObject("fields").containsKey("marker")).isTrue();
        HttpResponse<String> offTheSet = admin.post("/api/admin/persons", Json.createObjectBuilder()
                .add("name", "Clara").add("marker", Json.createObjectBuilder().add("tone", 4).add("style", "solid"))
                .build());
        assertThat(offTheSet.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(offTheSet).getJsonObject("fields").containsKey("marker.tone")).isTrue();
        assertThat(PersonsIT.array(admin.get("/api/admin/persons/markers"))).hasSize(33);

        HttpResponse<String> invalid = admin.post("/api/admin/persons", Json.createObjectBuilder()
                .add("name", "").add("shortLabel", "ABCD").build());
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(invalid).getJsonObject("fields").keySet()).contains("name", "shortLabel");

        assertThat(admin.postWithoutCsrf("/api/admin/persons", Json.createObjectBuilder().add("name", "X").build())
                .statusCode()).isEqualTo(403);
        assertThat(server.client().get("/api/admin/persons").statusCode()).isEqualTo(401);
    }

    @Test
    @Order(3)
    void updateAndReorder() throws Exception {
        HttpResponse<String> updated = admin.put("/api/admin/persons/" + annaId, Json.createObjectBuilder()
                .add("name", "Anna").add("marker", Json.createObjectBuilder().add("tone", 0).add("style", "outline"))
                .build());
        assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
        assertThat(ApiClient.json(updated).getJsonObject("marker").getString("style")).isEqualTo("outline");

        HttpResponse<String> order = admin.put("/api/admin/persons/order", Json.createObjectBuilder()
                .add("personIds", Json.createArrayBuilder().add(benId).add(annaId)).build());
        assertThat(order.statusCode()).as(order.body()).isEqualTo(200);
        assertThat(array(admin.get("/api/admin/persons")).getJsonObject(0).getString("id")).isEqualTo(benId);
        assertThat(ApiClient.json(admin.get("/api/admin/persons/" + annaId)).getString("name")).isEqualTo("Anna");
    }

    @Test
    @Order(4)
    void deletionShowsTheUsageFirstAndRemovesThePerson() throws Exception {
        JsonObject usage = ApiClient.json(admin.get("/api/admin/persons/" + annaId + "/usage"));
        assertThat(usage.getJsonArray("usage")).isEmpty();

        assertThat(admin.delete("/api/admin/persons/" + annaId + "?items=nonsense").statusCode()).isEqualTo(400);
        assertThat(admin.delete("/api/admin/persons/" + annaId + "?items=shared").statusCode()).isEqualTo(204);

        assertThat(admin.get("/api/admin/persons/" + annaId).statusCode()).isEqualTo(404);
        assertThat(admin.delete("/api/admin/persons/" + annaId).statusCode()).isEqualTo(404);
        assertThat(array(admin.get("/api/admin/persons"))).extracting(value -> value.asJsonObject().getString("id"))
                .containsExactly(benId);
    }

    @Test
    @Order(5)
    void widgetSchemasOfferThePersonFieldTypes() throws Exception {
        JsonArray types = array(admin.get("/api/admin/widget-types"));
        JsonObject agenda = types.stream().map(value -> value.asJsonObject())
                .filter(type -> type.getString("id").equals("calendar.agenda")).findFirst().orElseThrow();
        assertThat(agenda.getJsonObject("configSchema").toString()).contains("\"type\":\"multi-person\"",
                "\"emptyMeans\":\"all\"");
    }
}
