package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M7 round 3 (MAJOR).
 *
 * <p>Round 3 answers a stale layout version with 409 before it validates the widgets. But a rotation only increments
 * the layout version of pages whose widgets it had to move. A page whose widgets all sit in the top rows (fits both
 * the portrait grid 12x16 and the landscape grid 12x9) keeps its version. An editor opened on that page before the
 * rotation still shows 16 rows; the user drags a widget to row 12 and saves with the (still current) version: the
 * server validates against the new 12x9 grid and answers 400 {@code validation_failed} ("outside of the grid"),
 * on every save, while the editor's grid offers those rows. The draft preview answers 400 the same way ("preview
 * unavailable"). The editor never sees its conflict dialog (reload / overwrite) although its grid is stale, which is
 * the round-2 scenario again.
 *
 * <p>Expected: a save based on a grid that is no longer the target's grid is 409 {@code conflict} with the current
 * layout (e.g. the editor sends the grid it holds, or a target-level layout/grid version is compared).
 */
class M7RegridUnmovedPageAdversaryIT {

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
    void aSaveFromAnEditorOpenedBeforeARotationThatDidNotMoveThePageIsAConflict() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets",
                Json.createObjectBuilder().add("name", "Flur (Drehung, Seite unbewegt)").build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String target = "/api/admin/targets/" + ApiClient.json(created).getString("id");
        HttpResponse<String> page = admin.post(target + "/pages", Json.createObjectBuilder().add("name", "A").build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
        String layout = target + "/pages/" + ApiClient.json(page).getString("id") + "/layout";

        // the editor (portrait, 12x16) saves a layout that only uses the top rows
        HttpResponse<String> saved = admin.put(layout, Json.createObjectBuilder().add("version", 0)
                .add("widgets", widgets(3)).build());
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);
        int editorVersion = ApiClient.json(saved).getInt("version");

        // meanwhile the target is turned (landscape, 12x9); the page's widgets fit, so its version stays
        HttpResponse<String> rotated = admin.put(target, Json.createObjectBuilder().add("rotation", 90).build());
        assertThat(rotated.statusCode()).as(rotated.body()).isEqualTo(200);
        assertThat(ApiClient.json(rotated).getJsonObject("grid").getInt("rows")).isEqualTo(9);
        assertThat(ApiClient.json(admin.get(layout)).getInt("version")).isEqualTo(editorVersion);

        // the open editor still shows 16 rows: the user moves the text widget down to row 12 and saves
        HttpResponse<String> stale = admin.put(layout, Json.createObjectBuilder().add("version", editorVersion)
                .add("widgets", widgets(12)).build());

        assertThat(stale.statusCode())
                .as("a save based on the grid before the rotation: conflict dialog, not a validation error; body %s",
                        stale.body())
                .isEqualTo(409);
    }

    private static JsonArrayBuilder widgets(int textRow) {
        return Json.createArrayBuilder()
                .add(Json.createObjectBuilder().add("type", "core.clock").add("x", 0).add("y", 0).add("w", 12)
                        .add("h", 2).add("config", Json.createObjectBuilder()))
                .add(Json.createObjectBuilder().add("type", "core.text").add("x", 0).add("y", textRow).add("w", 12)
                        .add("h", 3).add("config", Json.createObjectBuilder().add("text", "unten")));
    }
}
