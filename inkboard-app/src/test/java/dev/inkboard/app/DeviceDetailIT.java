package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The device detail of the admin UI ({@code /ui/#/devices/<id>}) reads everything about a device from the target API
 * alone: besides the telemetry it needs when the next request is expected ({@code expectedNext}), the script version
 * the server expects ({@code scriptExpected}) and the model name ({@code telemetry.modelName}). These are the same
 * values as on {@code GET /api/admin/status}; the old web app keeps working with the unchanged rest of the shape.
 */
class DeviceDetailIT {

    private static EmbeddedInkboard server;
    private static ApiClient admin;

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

    @Test
    void theTargetCarriesExpectedNextScriptExpectedAndModelNameLikeTheStatusPage() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Küche").add("withDefaultPage", true).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject target = ApiClient.json(created);
        String id = target.getString("id");
        String token = target.getString("accessToken");

        // never seen: nothing expected yet, the expected script version is known
        JsonObject fresh = ApiClient.json(admin.get("/api/admin/targets/" + id));
        assertThat(fresh.isNull("expectedNext")).isTrue();
        assertThat(fresh.getInt("scriptExpected")).isEqualTo(statusOf(id).getInt("scriptExpected"));
        assertThat(fresh.getJsonObject("telemetry").isNull("modelName")).isTrue();
        assertThat(fresh.containsKey("accessToken")).as("the old web app still gets the token").isTrue();

        // the device fetches once and reports its model code
        Instant before = Instant.now();
        HttpResponse<byte[]> image = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                .send(HttpRequest.newBuilder(URI.create(server.baseUrl() + "/api/targets/" + id
                        + "/image.png?token=" + token + "&battery=64&charging=0&model=0G1&fw=5.16.2.1.1"))
                        .timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(image.statusCode()).isEqualTo(200);

        JsonObject seen = ApiClient.json(admin.get("/api/admin/targets/" + id));
        JsonObject status = statusOf(id);
        assertThat(seen.getString("expectedNext")).isEqualTo(status.getString("expectedNext"));
        assertThat(Instant.parse(seen.getString("expectedNext"))).isAfter(before);
        assertThat(seen.getJsonObject("telemetry").getString("modelName")).isEqualTo("Kindle Paperwhite 3")
                .isEqualTo(status.getString("modelName"));
        assertThat(seen.getJsonObject("telemetry").getInt("battery")).isEqualTo(64);

        // the list has the same fields
        JsonArray list = PersonsIT.array(admin.get("/api/admin/targets"));
        JsonObject listed = list.getValuesAs(JsonObject.class).stream()
                .filter(t -> t.getString("id").equals(id)).findFirst().orElseThrow();
        assertThat(listed.getString("expectedNext")).isEqualTo(seen.getString("expectedNext"));
        assertThat(listed.getInt("scriptExpected")).isEqualTo(seen.getInt("scriptExpected"));

        assertThat(admin.delete("/api/admin/targets/" + id).statusCode()).isEqualTo(204);
    }

    private static JsonObject statusOf(String id) throws Exception {
        JsonObject status = ApiClient.json(admin.get("/api/admin/status"));
        return status.getJsonArray("targets").getValuesAs(JsonObject.class).stream()
                .filter(t -> t.getString("id").equals(id)).findFirst().orElseThrow();
    }
}
