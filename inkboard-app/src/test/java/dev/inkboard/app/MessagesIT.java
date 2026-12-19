package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * M6b acceptance over HTTP against the packaged WAR: create a message, put the messages widget on a
 * page, the Kindle PNG contains the message (and not after it was switched off); session and CSRF
 * protect the API; the server rejects content outside the whitelist; previews.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MessagesIT {

    private static final String NEW_PASSWORD = "a-much-better-password";
    private static final String WELCOME = "{\"title\":\"Willkommen\",\"tags\":[\"gruss\"],"
            + "\"content\":{\"paragraphs\":[{\"align\":\"center\",\"runs\":[{\"text\":\"Willkommen \",\"bold\":true,"
            + "\"size\":\"XL\"},{\"text\":\"zuhause ♥\",\"italic\":true,\"size\":\"XL\"}]},"
            + "{\"bullet\":true,\"runs\":[{\"text\":\"Grüße aus Lauffen\",\"underline\":true}]}]}}";

    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String targetId;
    private static String token;
    private static String messageId;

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

    static JsonObject object(String text) {
        try (JsonReader reader = Json.createReader(new StringReader(text))) {
            return reader.readObject();
        }
    }

    static JsonArray array(String text) {
        try (JsonReader reader = Json.createReader(new StringReader(text))) {
            return reader.readArray();
        }
    }

    @Test
    @Order(1)
    void theMessagesApiNeedsASessionAndTheCsrfHeader() throws Exception {
        ApiClient anonymous = server.client();
        assertThat(anonymous.get("/api/admin/messages").statusCode()).isEqualTo(401);
        HttpResponse<String> noCsrf = admin.postWithoutCsrf("/api/admin/messages", object(WELCOME));
        assertThat(noCsrf.statusCode()).isEqualTo(403);
        assertThat(ApiClient.json(noCsrf).getString("code")).isEqualTo("csrf_invalid");
        assertThat(array(admin.get("/api/admin/messages").body())).isEmpty();
    }

    @Test
    @Order(2)
    void createAMessage() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/messages", object(WELCOME));

        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonObject message = ApiClient.json(created);
        messageId = message.getString("id");
        assertThat(message.getJsonObject("content").getJsonArray("paragraphs")).hasSize(2);
        assertThat(message.getBoolean("enabled")).isTrue();
        assertThat(created.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(array(admin.get("/api/admin/messages").body())).hasSize(1);
    }

    @Test
    @Order(3)
    void theServerRejectsContentOutsideTheWhitelist() throws Exception {
        HttpResponse<String> html = admin.post("/api/admin/messages", object(
                "{\"title\":\"x\",\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"x\",\"html\":\"<script>alert(1)</script>\"}]}]}}"));
        assertThat(html.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(html).getJsonObject("fields").getString("content.paragraphs[0].runs[0].html"))
                .isEqualTo("unknown key");
        HttpResponse<String> bidi = admin.post("/api/admin/messages", object(
                "{\"title\":\"x\",\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"a\\u202Eb\"}]}]}}"));
        assertThat(bidi.statusCode()).isEqualTo(400);
        assertThat(array(admin.get("/api/admin/messages").body())).hasSize(1);
    }

    @Test
    @Order(10)
    void theWidgetOnAPageShowsTheMessageInTheKindlePng() throws Exception {
        HttpResponse<String> target = admin.post("/api/admin/targets", Json.createObjectBuilder().add("name", "Flur").build());
        assertThat(target.statusCode()).as(target.body()).isEqualTo(201);
        targetId = ApiClient.json(target).getString("id");
        token = ApiClient.json(target).getString("accessToken");

        // the widget type is in the palette, with the stored message as an option
        JsonArray types = array(admin.get("/api/admin/widget-types").body());
        JsonObject type = types.stream().map(v -> (JsonObject) v)
                .filter(t -> "messages.message".equals(t.getString("id"))).findFirst().orElseThrow();
        assertThat(type.getString("module")).isEqualTo("messages");
        assertThat(type.getJsonObject("configSchema").toString()).contains(messageId);

        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Start")
                .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("type", "messages.message").add("x", 0).add("y", 0).add("w", 12).add("h", 6)
                        .add("config", Json.createObjectBuilder().add("mode", "fixed").add("message", messageId))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);

        BufferedImage on = kindleImage();
        assertThat(on.getWidth()).isEqualTo(1072);
        assertThat(on.getHeight()).isEqualTo(1448);
        int widgetBottom = 1412 * 6 / 16;
        assertThat(dark(on, 0, widgetBottom)).as("message text in the widget area").isGreaterThan(5000);

        // switched off: the widget area stays empty
        HttpResponse<String> off = admin.patch("/api/admin/messages/" + messageId,
                Json.createObjectBuilder().add("enabled", false).build());
        assertThat(off.statusCode()).as(off.body()).isEqualTo(200);
        assertThat(dark(kindleImage(), 0, widgetBottom)).isZero();
        assertThat(admin.patch("/api/admin/messages/" + messageId,
                Json.createObjectBuilder().add("enabled", true).build()).statusCode()).isEqualTo(200);
    }

    @Test
    @Order(11)
    void theRefreshRotationAdvancesWithDeviceFetches() throws Exception {
        HttpResponse<String> second = admin.post("/api/admin/messages", object("{\"title\":\"Zweite\","
                + "\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"Zweite Nachricht mit viel mehr Text, damit sich"
                + " das Bild deutlich unterscheidet\"}]}]}}"));
        assertThat(second.statusCode()).as(second.body()).isEqualTo(201);
        String pageId = array(admin.get("/api/admin/targets/" + targetId + "/pages").body()).getJsonObject(0)
                .getString("id");
        JsonObject layout = ApiClient.json(admin.get("/api/admin/targets/" + targetId + "/pages/" + pageId + "/layout"));
        HttpResponse<String> saved = admin.put("/api/admin/targets/" + targetId + "/pages/" + pageId + "/layout",
                Json.createObjectBuilder().add("version", layout.getInt("version"))
                        .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder()
                                .add("type", "messages.message").add("x", 0).add("y", 0).add("w", 12).add("h", 6)
                                .add("config", Json.createObjectBuilder().add("rotation", "refresh")))).build());
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);

        int widgetBottom = 1412 * 6 / 16;
        int first = dark(kindleImage(), 0, widgetBottom);
        Thread.sleep(6_000); // the rotation steps at most once per 5 s (one fetch = one step)
        int next = dark(kindleImage(), 0, widgetBottom);
        assertThat(first).isPositive();
        assertThat(next).isPositive().isNotEqualTo(first);
    }

    @Test
    @Order(20)
    void theDraftPreviewRendersAtTheWidgetSizeAndWarnsAboutMissingGlyphs() throws Exception {
        HttpResponse<byte[]> preview = admin.postBytes("/api/admin/messages/preview.png?at="
                + URLEncoder.encode("2026-12-07T07:30:00+01:00", StandardCharsets.UTF_8), object(
                "{\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"Hallo 🎉 ♥\",\"size\":\"XL\"}]}]},"
                        + "\"w\":6,\"h\":4,\"targetId\":\"" + targetId + "\"}"));

        assertThat(preview.statusCode()).isEqualTo(200);
        assertThat(preview.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(preview.headers().firstValue("X-Inkboard-Unsupported-Characters")).contains("U+1F389");
        PngInfo info = PngInfo.of(preview.body());
        assertThat(info.width()).isEqualTo(536);
        assertThat(info.height()).isEqualTo(353);
        assertThat(info.colorType()).isZero();
        assertThat(info.bitDepth()).isEqualTo(8);
        assertThat(info.grays()).hasSizeLessThanOrEqualTo(16);

        HttpResponse<byte[]> saved = admin.getBytes("/api/admin/messages/" + messageId + "/preview.png?w=4&h=2");
        assertThat(saved.statusCode()).isEqualTo(200);
        assertThat(PngInfo.of(saved.body()).width()).isEqualTo(357);
    }

    @Test
    @Order(30)
    void updateWithAStaleVersionIsAConflictAndDeleteRemoves() throws Exception {
        JsonObject current = ApiClient.json(admin.get("/api/admin/messages/" + messageId));
        JsonObject change = Json.createObjectBuilder(object(WELCOME)).add("version", current.getInt("version"))
                .add("title", "Neu").build();
        assertThat(admin.put("/api/admin/messages/" + messageId, change).statusCode()).isEqualTo(200);
        HttpResponse<String> stale = admin.put("/api/admin/messages/" + messageId, change);
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(ApiClient.json(stale).getJsonObject("current").getString("title")).isEqualTo("Neu");

        assertThat(admin.delete("/api/admin/messages/" + messageId).statusCode()).isEqualTo(204);
        assertThat(admin.get("/api/admin/messages/" + messageId).statusCode()).isEqualTo(404);
        assertThat(server.output()).doesNotContain("Exception in").doesNotContain("SEVERE");
    }

    @Test
    @Order(40)
    void anAddresseeShowsItsMarkerAndDeletingThePersonKeepsTheMessage() throws Exception {
        HttpResponse<String> person = admin.post("/api/admin/persons", Json.createObjectBuilder()
                .add("name", "Anna").add("shortLabel", "AN")
                .add("marker", Json.createObjectBuilder().add("tone", 0).add("style", "solid")).build());
        assertThat(person.statusCode()).as(person.body()).isEqualTo(201);
        String annaId = ApiClient.json(person).getString("id");

        String hello = "\"content\":{\"paragraphs\":[{\"align\":\"center\",\"runs\":[{\"text\":\"Hallo Anna\","
                + "\"size\":\"L\"}]}]}";
        HttpResponse<String> unknown = admin.post("/api/admin/messages",
                object("{\"title\":\"x\",\"addressees\":[\"987654\"]," + hello + "}"));
        assertThat(unknown.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(unknown).getString("code")).isEqualTo("unknown_person");

        HttpResponse<String> created = admin.post("/api/admin/messages",
                object("{\"title\":\"Für Anna\",\"addressees\":[\"" + annaId + "\"]," + hello + "}"));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = ApiClient.json(created).getString("id");
        assertThat(ApiClient.json(created).getJsonArray("addressees").getString(0)).isEqualTo(annaId);

        String pageId = array(admin.get("/api/admin/targets/" + targetId + "/pages").body()).getJsonObject(0)
                .getString("id");
        JsonObject layout = ApiClient.json(admin.get("/api/admin/targets/" + targetId + "/pages/" + pageId + "/layout"));
        HttpResponse<String> saved = admin.put("/api/admin/targets/" + targetId + "/pages/" + pageId + "/layout",
                Json.createObjectBuilder().add("version", layout.getInt("version"))
                        .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder()
                                .add("type", "messages.message").add("x", 0).add("y", 0).add("w", 12).add("h", 3)
                                .add("config", Json.createObjectBuilder().add("mode", "fixed").add("message", id))))
                        .build());
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);

        int widgetBottom = 1412 * 3 / 16;
        BufferedImage before = kindleImage();
        assertThat(dark(before, 0, 60, 0, widgetBottom)).as("Anna's marker left of the text").isGreaterThan(300);

        JsonObject usage = ApiClient.json(admin.get("/api/admin/persons/" + annaId + "/usage"));
        assertThat(usage.toString()).contains("messages");

        assertThat(admin.delete("/api/admin/persons/" + annaId + "?items=delete").statusCode()).isEqualTo(204);
        HttpResponse<String> after = admin.get("/api/admin/messages/" + id);
        assertThat(after.statusCode()).as("the message stays").isEqualTo(200);
        assertThat(ApiClient.json(after).getJsonArray("addressees")).isEmpty();
        BufferedImage later = kindleImage();
        assertThat(dark(later, 0, 60, 0, widgetBottom)).as("no marker any more").isZero();
        assertThat(dark(later, 0, later.getWidth(), 0, widgetBottom)).as("the message still renders")
                .isGreaterThan(1000);
        assertThat(server.output()).doesNotContain("Exception in").doesNotContain("SEVERE");
    }

    static int dark(BufferedImage image, int x0, int x1, int y0, int y1) {
        int count = 0;
        for (int y = y0; y < Math.min(y1, image.getHeight()); y++) {
            for (int x = x0; x < Math.min(x1, image.getWidth()); x++) {
                if ((image.getRaster().getSample(x, y, 0)) < 128) {
                    count++;
                }
            }
        }
        return count;
    }

    private static BufferedImage kindleImage() throws Exception {
        HttpResponse<byte[]> image = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8));
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(PngInfo.of(image.body()).grays()).hasSizeLessThanOrEqualTo(16);
        return ImageIO.read(new ByteArrayInputStream(image.body()));
    }

    static int dark(BufferedImage image, int fromY, int toY) {
        int count = 0;
        for (int y = fromY; y < Math.min(toY, image.getHeight()); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getRaster().getSample(x, y, 0)) < 128) {
                    count++;
                }
            }
        }
        return count;
    }
}
