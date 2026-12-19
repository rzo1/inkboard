package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * The sun &amp; moon widget over HTTP against the packaged WAR: offered in the widget catalog with its config
 * schema, saved on a page of a target in Lauffen, rendered by the Kindle endpoint and the previews without any
 * outbound request (no data source), deterministic for a fixed clock, different on another day, and a friendly
 * notice for a target without location.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SunMoonIT {

    private static final String NEW_PASSWORD = "sunmoon-admin-password";
    /** Saturday 19 December 2026, 14:00 in Lauffen. */
    private static final String AT = "2026-12-19T13:00:00Z";

    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String targetId;
    private static String token;
    private static String pageId;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = server.client();
        assertThat(admin.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD).statusCode()).isEqualTo(200);
        assertThat(admin.changePassword(EmbeddedInkboard.BOOTSTRAP_PASSWORD, NEW_PASSWORD).statusCode()).isEqualTo(200);
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    @Test
    @Order(1)
    void theWidgetIsInTheCatalogWithItsConfigSchema() throws Exception {
        HttpResponse<String> response = admin.get("/api/admin/widget-types");
        assertThat(response.statusCode()).isEqualTo(200);
        JsonObject type = Json.createReader(new java.io.StringReader(response.body())).readArray()
                .getValuesAs(JsonObject.class).stream().filter(t -> t.getString("id").equals("weather.sunmoon"))
                .findFirst().orElseThrow();
        assertThat(type.getString("module")).isEqualTo("weather");
        assertThat(type.getJsonObject("name").getString("de")).isEqualTo("Sonne & Mond");
        assertThat(type.getJsonObject("name").getString("en")).isEqualTo("Sun & moon");
        assertThat(type.getJsonObject("configSchema").getJsonArray("fields").getValuesAs(JsonObject.class))
                .extracting(f -> f.getString("key"))
                .containsExactly("showSun", "showMoon", "showDayLengthChange", "showTwilight", "showSolarNoon",
                        "showMoonTimes", "layout", "style");
    }

    @Test
    @Order(2)
    void aPageWithTheWidgetIsSavedAndInvalidConfigIsRejected() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Flur").add("latitude", 49.076).add("longitude", 9.146).build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        targetId = ApiClient.json(created).getString("id");
        token = ApiClient.json(created).getString("accessToken");

        HttpResponse<String> invalid = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Kaputt")
                .add("widgets", Json.createArrayBuilder()
                        .add(widget(0, 0, 6, 3, Json.createObjectBuilder().add("layout", "diagonal"))))
                .build());
        assertThat(invalid.statusCode()).as(invalid.body()).isEqualTo(400);

        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Himmel")
                .add("widgets", Json.createArrayBuilder()
                        .add(widget(0, 0, 12, 4, Json.createObjectBuilder().add("showTwilight", true)
                                .add("showMoonTimes", true)))
                        .add(widget(0, 4, 6, 6, Json.createObjectBuilder().add("style", "large")))
                        .add(widget(6, 4, 6, 6, Json.createObjectBuilder().add("showSun", false))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
        pageId = ApiClient.json(page).getString("id");
    }

    @Test
    @Order(3)
    void theKindleEndpointAndThePreviewRenderTheWidget() throws Exception {
        HttpResponse<byte[]> kindle = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8) + "&battery=80");
        assertThat(kindle.statusCode()).isEqualTo(200);
        assertThat(kindle.headers().firstValue("Cache-Control")).contains("no-store");
        AcceptanceIT.assertKindlePng(kindle.body(), 1072, 1448);

        byte[] preview = previewAt(AT);
        AcceptanceIT.assertKindlePng(preview, 1072, 1448);
        assertThat(previewAt(AT)).as("deterministic for a fixed clock").isEqualTo(preview);
        // a week later: other day length, other moon phase
        assertThat(Arrays.equals(previewAt("2026-12-26T13:00:00Z"), preview)).isFalse();

        HttpResponse<byte[]> widgetPreview = admin.postBytes("/api/admin/targets/" + targetId
                + "/widget-preview.png?at=" + AT, Json.createObjectBuilder().add("type", "weather.sunmoon")
                .add("w", 6).add("h", 3).add("config", Json.createObjectBuilder().add("style", "large")).build());
        assertThat(widgetPreview.statusCode()).isEqualTo(200);
        assertThat(PngInfo.of(widgetPreview.body()).grays()).hasSizeGreaterThan(1).hasSizeLessThanOrEqualTo(16);
    }

    @Test
    @Order(4)
    void aTargetWithoutLocationShowsANoticeInsteadOfFailing() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/targets",
                Json.createObjectBuilder().add("name", "Ohne Ort").build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = ApiClient.json(created).getString("id");
        String accessToken = ApiClient.json(created).getString("accessToken");
        HttpResponse<String> page = admin.post("/api/admin/targets/" + id + "/pages", Json.createObjectBuilder()
                .add("name", "Himmel").add("widgets", Json.createArrayBuilder()
                        .add(widget(0, 0, 12, 4, Json.createObjectBuilder()))).build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);

        HttpResponse<byte[]> kindle = admin.getBytes("/api/targets/" + id + "/image.png?token="
                + URLEncoder.encode(accessToken, StandardCharsets.UTF_8));
        assertThat(kindle.statusCode()).isEqualTo(200);
        AcceptanceIT.assertKindlePng(kindle.body(), 1072, 1448);
    }

    private static byte[] previewAt(String at) throws Exception {
        HttpResponse<byte[]> response = admin.getBytes("/api/admin/targets/" + targetId + "/pages/" + pageId
                + "/preview.png?view=device&at=" + at);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    private static JsonObject widget(int x, int y, int w, int h, JsonObjectBuilder config) {
        return Json.createObjectBuilder().add("type", "weather.sunmoon").add("x", x).add("y", y).add("w", w)
                .add("h", h).add("config", config).build();
    }
}
