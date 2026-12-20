package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Verification round 3 of the admin UI refresh, end to end: the device settings carry a version (a concurrent change
 * is a 409 with the current target instead of being overwritten), and a malformed Cookie header is no server error.
 */
class VerificationR3IT {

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
    void aStaleDeviceSettingsVersionIsAConflictAndDoesNotRevertTheOtherChange() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Küche Test").build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject opened = ApiClient.json(created);
        String id = opened.getString("id");
        int version = opened.getInt("version");

        // another client renames it (without a version: last writer wins, as before)
        HttpResponse<String> elsewhere = admin.put("/api/admin/targets/" + id,
                Json.createObjectBuilder().add("name", "Flur Extern").build());
        assertThat(elsewhere.statusCode()).as(elsewhere.body()).isEqualTo(200);
        assertThat(ApiClient.json(elsewhere).getInt("version")).isGreaterThan(version);

        // the device page opened before saves an unrelated field with every field of its form
        HttpResponse<String> stale = admin.put("/api/admin/targets/" + id, Json.createObjectBuilder()
                .add("version", version).add("name", "Küche Test").add("footerCorner", "top-left").build());
        assertThat(stale.statusCode()).as(stale.body()).isEqualTo(409);
        JsonObject error = ApiClient.json(stale);
        assertThat(error.getString("code")).isEqualTo("conflict");
        assertThat(error.getJsonObject("current").getString("name")).isEqualTo("Flur Extern");
        int current = error.getJsonObject("current").getInt("version");

        JsonObject after = ApiClient.json(admin.get("/api/admin/targets/" + id));
        assertThat(after.getString("name")).isEqualTo("Flur Extern");
        assertThat(after.getString("footerCorner")).isEqualTo("bottom-right");

        // with the current version it saves and counts up
        HttpResponse<String> fresh = admin.put("/api/admin/targets/" + id, Json.createObjectBuilder()
                .add("version", current).add("footerCorner", "top-left").build());
        assertThat(fresh.statusCode()).as(fresh.body()).isEqualTo(200);
        assertThat(ApiClient.json(fresh).getInt("version")).isEqualTo(current + 1);
        assertThat(ApiClient.json(fresh).getString("name")).isEqualTo("Flur Extern");

        // a version that is not a number is a validation error
        HttpResponse<String> bad = admin.put("/api/admin/targets/" + id, Json.createObjectBuilder()
                .add("version", "x").build());
        assertThat(bad.statusCode()).as(bad.body()).isEqualTo(400);
    }

    @Test
    void aMalformedCookieHeaderIsNoServerError() throws Exception {
        ApiClient anonymous = server.client();
        HttpResponse<String> session = anonymous.getWithCookie("/api/admin/session", ",;;");
        assertThat(session.statusCode()).as(session.body()).isIn(200, 401);
        HttpResponse<String> targets = anonymous.getWithCookie("/api/admin/targets", ",;;");
        assertThat(targets.statusCode()).as(targets.body()).isEqualTo(401);
    }

    @Test
    void theSessionNextToAMalformedCookieStillCounts() throws Exception {
        ApiClient browser = server.client();
        HttpResponse<String> login = browser.login("an-e2e-password-for-m2");
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        String header = login.headers().firstValue("Set-Cookie").orElseThrow();
        String cookie = header.substring(0, header.indexOf(';'));
        HttpResponse<String> targets = browser.getWithCookie("/api/admin/targets", ",; " + cookie);
        assertThat(targets.statusCode()).as(targets.body()).isEqualTo(200);
    }
}
