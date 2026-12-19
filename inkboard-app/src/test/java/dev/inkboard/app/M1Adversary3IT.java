package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M1 round 3: end-to-end findings against the packaged WAR (tomee-embedded).
 *
 * <p>MAJOR findings always run; MINOR ones only with {@code -Dinkboard.adversary.minor=true}.
 */
class M1Adversary3IT {

    private static final String NEW_PASSWORD = "adversary3-password-1";

    private static EmbeddedInkboard server;
    private static ApiClient admin;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = server.client();
        assertThat(admin.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD).statusCode()).isEqualTo(200);
        assertThat(admin.changePassword(EmbeddedInkboard.BOOTSTRAP_PASSWORD, NEW_PASSWORD).statusCode())
                .isEqualTo(200);
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    /**
     * MAJOR. {@code RequestGuardFilter} has ONE semaphore of 8 body-buffering permits for everybody,
     * and a request keeps its permit while it blocks reading the body. An unauthenticated client
     * that opens 8 connections announcing a small login body ({@code Content-Length: 1000}, well
     * under the 8 KiB anonymous limit) and sends only one byte holds all 8 permits: each for about
     * 20 s when silent (connector {@code connectionTimeout}), about 18 s when trickling (the 10 s
     * deadline is only checked after a read returns). Every other request with a body, including
     * the admin's own login and every change in the admin UI, gets {@code 503 busy} after 2 s.
     * Reconnecting every ~18 s keeps the admin locked out indefinitely with 8 sockets. Reproduced on
     * the real distribution: "admin login while 8 slow senders: 503 busy", with 7: 200.
     *
     * <p>Expected: slow anonymous senders cannot lock out login and authenticated writes (e.g. no
     * shared permit for small anonymous bodies, or a permit only taken once bytes have arrived, or
     * separate pools per class of request).
     */
    @Test
    void slowAnonymousBodiesDoNotLockTheAdminOut() throws Exception {
        URI base = URI.create(server.baseUrl());
        List<Socket> slow = new ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) {
                Socket socket = new Socket(base.getHost(), base.getPort());
                OutputStream out = socket.getOutputStream();
                out.write(("POST /api/admin/login HTTP/1.1\r\nHost: " + base.getHost() + ":" + base.getPort()
                        + "\r\nContent-Type: application/json\r\nX-CSRF-Token: x\r\nContent-Length: 1000\r\n\r\n{")
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                slow.add(socket);
            }
            Thread.sleep(500); // the 8 requests are now blocked reading their bodies

            HttpResponse<String> login = server.client().login(NEW_PASSWORD);
            assertThat(login.statusCode()).as("admin login while 8 anonymous clients trickle their bodies: %s",
                    login.body()).isEqualTo(200);
        } finally {
            for (Socket socket : slow) {
                socket.close();
            }
        }
    }

    /**
     * MINOR. The token header wins over the query even when it is empty: a request with
     * {@code X-Inkboard-Token:} (empty, e.g. a client or proxy that always sets the header from an
     * unset variable) and the correct {@code ?token=} is refused with 401. Reproduced with curl on
     * the real distribution. Expected: an empty or blank header counts as absent.
     */
    @Test
    void anEmptyTokenHeaderDoesNotOverrideTheQueryToken() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Leerer Header").add("withDefaultPage", true).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject target = ApiClient.json(created);
        HttpResponse<byte[]> image = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(
                server.baseUrl() + "/api/targets/" + target.getString("id") + "/image.png?token="
                        + target.getString("accessToken"))).header("X-Inkboard-Token", "").GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(image.statusCode()).isEqualTo(200);
    }

    /**
     * MINOR. {@code LayoutMemory.restore} is all-or-nothing on the widget id set. Rotate a target
     * 0 -> 90, delete one widget in the landscape editor, rotate back: the remembered portrait
     * layout is discarded completely because one id is missing, and the remaining widgets keep the
     * squeezed landscape positions (battery at row 8 of 16 instead of row 15). Expected: the
     * remaining widgets get their remembered portrait geometry back (deleted ones stay deleted).
     */
    @Test
    void rotatingBackRestoresTheRememberedGeometryOfTheRemainingWidgets() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Gedächtnis").add("withDefaultPage", true).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = ApiClient.json(created).getString("id");
        String pageId = Json.createReader(new StringReader(admin.get("/api/admin/targets/" + id + "/pages").body()))
                .readArray().getJsonObject(0).getString("id");
        String layoutPath = "/api/admin/targets/" + id + "/pages/" + pageId + "/layout";
        JsonObject portrait = ApiClient.json(admin.get(layoutPath));
        JsonObject battery = widgetOfType(portrait, "core.battery");

        assertThat(admin.put("/api/admin/targets/" + id, Json.createObjectBuilder().add("rotation", 90).build())
                .statusCode()).isEqualTo(200);
        JsonObject landscape = ApiClient.json(admin.get(layoutPath));
        JsonArrayBuilder withoutClock = Json.createArrayBuilder();
        for (JsonValue value : landscape.getJsonArray("widgets")) {
            if (!"core.clock".equals(value.asJsonObject().getString("type"))) {
                withoutClock.add(value);
            }
        }
        HttpResponse<String> saved = admin.put(layoutPath, Json.createObjectBuilder()
                .add("version", landscape.getInt("version")).add("widgets", withoutClock).build());
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        assertThat(admin.put("/api/admin/targets/" + id, Json.createObjectBuilder().add("rotation", 0).build())
                .statusCode()).isEqualTo(200);

        JsonObject back = widgetOfType(ApiClient.json(admin.get(layoutPath)), "core.battery");
        assertThat(back.getInt("y")).as("battery row after 0 -> 90 (clock deleted) -> 0")
                .isEqualTo(battery.getInt("y"));
    }

    private static JsonObject widgetOfType(JsonObject layout, String type) {
        for (JsonValue value : layout.getJsonArray("widgets")) {
            if (type.equals(value.asJsonObject().getString("type"))) {
                return value.asJsonObject();
            }
        }
        throw new AssertionError("no " + type + " in " + layout);
    }
}
