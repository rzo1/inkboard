package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M7 round 2 (MAJOR).
 *
 * <p>An editor is open on a page (layout version n, portrait grid 12x16). In the PWA's new target settings form the
 * owner turns the target to 90 degrees: {@code TargetService.updateTarget} moves the widgets into the 12x9 grid and
 * increments the page's layout version, documented as "an editor with the old layout gets a 409". The open editor
 * then saves its (old-grid) layout with version n. {@code TargetResource.saveLayout} validates the widgets against
 * the <em>new</em> grid before it compares the version, so the answer is 400 {@code validation_failed}
 * ("widgets[0]: outside of the grid (12 columns, 9 rows)"): the editor shows a validation banner on a widget the
 * user did not touch instead of its conflict dialog (reload / overwrite), and every further save fails the same way.
 *
 * <p>Expected: a stale version is 409 {@code conflict} with {@code current} (the regridded layout), whatever the
 * widgets of the stale request look like.
 */
class M7RegridStaleEditorAdversaryIT {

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
    void aSaveFromAnEditorOpenedBeforeARotationIsAConflictNotAValidationError() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets",
                Json.createObjectBuilder().add("name", "Flur (Drehung)").build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String target = "/api/admin/targets/" + ApiClient.json(created).getString("id");
        HttpResponse<String> page = admin.post(target + "/pages", Json.createObjectBuilder().add("name", "A").build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
        String layout = target + "/pages/" + ApiClient.json(page).getString("id") + "/layout";

        // the editor saves a portrait layout (12x16) with a widget in the lower half
        HttpResponse<String> saved = admin.put(layout, Json.createObjectBuilder().add("version", 0)
                .add("widgets", widgets()).build());
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        int editorVersion = ApiClient.json(saved).getInt("version");

        // meanwhile the target settings form turns the target (landscape, 12x9): the page is regridded
        HttpResponse<String> rotated = admin.put(target, Json.createObjectBuilder().add("rotation", 90).build());
        assertThat(rotated.statusCode()).as(rotated.body()).isEqualTo(200);
        assertThat(ApiClient.json(rotated).getJsonObject("grid").getInt("rows")).isEqualTo(9);

        // the open editor saves again with the version and grid it still holds
        HttpResponse<String> stale = admin.put(layout, Json.createObjectBuilder().add("version", editorVersion)
                .add("widgets", widgets()).build());

        assertThat(stale.statusCode()).as(stale.body()).isEqualTo(409);
        JsonObject body = ApiClient.json(stale);
        assertThat(body.getString("code")).isEqualTo("conflict");
        assertThat(body.getJsonObject("current").getInt("version")).isGreaterThan(editorVersion);
    }

    private static JsonArrayBuilder widgets() {
        return Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("type", "core.clock").add("x", 0).add("y", 0).add("w", 12)
                        .add("h", 3).add("config", Json.createObjectBuilder()))
                .add(Json.createObjectBuilder().add("type", "core.text").add("x", 0).add("y", 12).add("w", 12)
                        .add("h", 4).add("config", Json.createObjectBuilder().add("text", "unten")));
    }
}
