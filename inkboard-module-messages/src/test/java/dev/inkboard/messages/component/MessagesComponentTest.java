package dev.inkboard.messages.component;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.db.ModuleMigrator;
import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.messages.store.MessageService;
import dev.inkboard.messages.web.MessagesResource;
import dev.inkboard.messages.widget.MessageWidget;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigField;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonValue;
import jakarta.ws.rs.core.Response;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.imageio.ImageIO;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Wiring, REST resource and database of the messages module inside the real core: module and widget
 * discovery, Flyway migrations, CRUD with validation and optimistic locking (JPA, JTA), the widget
 * on a page through the core's renderer and the Kindle endpoint's service, previews.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class MessagesComponentTest extends MessagesComponentTestBase {

    @Inject
    private ModuleRegistry registry;

    @Inject
    private ModuleMigrator migrator;

    @Inject
    private Jdbc jdbc;

    @Inject
    private MessagesResource resource;

    @Inject
    private MessageService service;

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private RenderService render;

    @Inject
    private SecretCipher cipher;

    static final String WELCOME = "{\"title\":\"Willkommen\",\"tags\":[\"Gruss\",\" Morgen \"],"
            + "\"content\":{\"paragraphs\":[{\"align\":\"center\",\"runs\":[{\"text\":\"Willkommen \",\"bold\":true,"
            + "\"size\":\"XL\"},{\"text\":\"zuhause ♥\",\"italic\":true,\"size\":\"XL\"}]},"
            + "{\"bullet\":true,\"runs\":[{\"text\":\"Grüße\",\"underline\":true}]}]}}";

    @BeforeEach
    void clean() {
        TestClock.reset();
        jdbc.update("DELETE FROM messages_message");
    }

    static JsonObject json(Response response) {
        try (JsonReader reader = Json.createReader(new StringReader((String) response.getEntity()))) {
            return reader.readObject();
        }
    }

    static JsonArray array(Response response) {
        try (JsonReader reader = Json.createReader(new StringReader((String) response.getEntity()))) {
            return reader.readArray();
        }
    }

    static byte[] body(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private JsonObject create(String json) {
        Response response = resource.create(body(json), null);
        assertThat(response.getStatus()).as(String.valueOf(response.getEntity())).isEqualTo(201);
        return json(response);
    }

    @Test
    void theModuleAndItsWidgetAreDiscoveredAndMigrated() {
        assertThat(registry.moduleIds()).contains("core", "messages");
        assertThat(registry.widgetTypesOf("messages")).extracting(WidgetType::id).containsExactly("messages.message");
        assertThat(migrator.lastRun()).containsEntry("messages", 2); // V1 messages, V2 addressees
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM \"flyway_schema_history_messages\" WHERE \"success\" AND \"type\" = 'SQL'",
                row -> row.getInt(1))).contains(2);
    }

    @Test
    void createReadUpdateDelete() {
        JsonObject created = create(WELCOME);
        String id = created.getString("id");
        assertThat(created.getString("title")).isEqualTo("Willkommen");
        assertThat(created.getBoolean("enabled")).isTrue();
        assertThat(created.getJsonArray("tags")).extracting(v -> ((jakarta.json.JsonString) v).getString())
                .containsExactly("gruss", "morgen");
        assertThat(created.get("schedule")).isEqualTo(JsonValue.NULL);
        assertThat(created.getBoolean("activeNow")).isTrue();
        // canonical content, stored as JSON, never HTML
        assertThat(created.getJsonObject("content").toString()).isEqualTo("{\"version\":1,\"paragraphs\":["
                + "{\"align\":\"center\",\"runs\":[{\"text\":\"Willkommen \",\"bold\":true,\"size\":\"XL\"},"
                + "{\"text\":\"zuhause ♥\",\"italic\":true,\"size\":\"XL\"}]},"
                + "{\"bullet\":true,\"runs\":[{\"text\":\"Grüße\",\"underline\":true}]}]}");
        assertThat(jdbc.queryOne("SELECT content FROM messages_message WHERE id = ?", row -> row.getString(1), id).orElseThrow())
                .startsWith("{\"version\":1").doesNotContain("<");
        // the heart is drawn as a vector symbol: a hint, no warning about missing glyphs
        assertThat(created.getJsonArray("warnings")).hasSize(1);
        assertThat(created.getJsonArray("warnings").getJsonObject(0).getString("code")).isEqualTo("symbols_drawn");

        assertThat(json(resource.get(id, null)).getString("id")).isEqualTo(id);
        assertThat(array(resource.list(null))).hasSize(1);
        assertThat(array(resource.tags())).extracting(v -> ((jakarta.json.JsonString) v).getString())
                .containsExactly("gruss", "morgen");

        int version = created.getInt("version");
        Response updated = resource.update(id, body("{\"version\":" + version + ",\"title\":\"Hallo\",\"enabled\":false,"
                + "\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"Hallo 🎉\"}]}]},"
                + "\"schedule\":{\"days\":[\"MON\"],\"start\":\"06:00\",\"end\":\"09:00\"}}"), "Europe/Berlin");
        assertThat(updated.getStatus()).as(String.valueOf(updated.getEntity())).isEqualTo(200);
        JsonObject after = json(updated);
        assertThat(after.getInt("version")).isGreaterThan(version);
        assertThat(after.getBoolean("enabled")).isFalse();
        assertThat(after.getJsonObject("schedule").toString())
                .isEqualTo("{\"from\":null,\"until\":null,\"days\":[\"MON\"],\"start\":\"06:00\",\"end\":\"09:00\"}");
        assertThat(after.getJsonArray("warnings").getJsonObject(0).getString("code")).isEqualTo("unsupported_characters");
        assertThat(after.getJsonArray("warnings").getJsonObject(0).getJsonArray("codePoints").getString(0))
                .isEqualTo("U+1F389");

        // a stale version: 409 with the current state
        Response conflict = resource.update(id, body("{\"version\":" + version + ",\"title\":\"x\","
                + "\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"x\"}]}]}}"), null);
        assertThat(conflict.getStatus()).isEqualTo(409);
        assertThat(json(conflict).getString("code")).isEqualTo("conflict");
        assertThat(json(conflict).getJsonObject("current").getString("title")).isEqualTo("Hallo");

        Response toggled = resource.patch(id, body("{\"enabled\":true}"), null);
        assertThat(json(toggled).getBoolean("enabled")).isTrue();

        assertThat(resource.delete(id).getStatus()).isEqualTo(204);
        assertThat(resource.get(id, null).getStatus()).isEqualTo(404);
        assertThat(resource.delete(id).getStatus()).isEqualTo(404);
        assertThat(resource.get("../../etc/passwd", null).getStatus()).isEqualTo(404);
    }

    @Test
    void theServerRejectsEverythingOutsideTheWhitelist() {
        Response html = resource.create(body("{\"title\":\"x\",\"content\":\"<p onclick=alert(1)>Hi</p>\"}"), null);
        assertThat(html.getStatus()).isEqualTo(400);
        assertThat(json(html).getString("code")).isEqualTo("validation_failed");

        Response style = resource.create(body("{\"title\":\"x\",\"content\":{\"paragraphs\":[{\"runs\":"
                + "[{\"text\":\"Hi\",\"style\":\"color:red\"}]}]}}"), null);
        assertThat(style.getStatus()).isEqualTo(400);
        assertThat(json(style).getJsonObject("fields").getString("content.paragraphs[0].runs[0].style"))
                .isEqualTo("unknown key");

        Response bidi = resource.create(body("{\"title\":\"x\",\"content\":{\"paragraphs\":[{\"runs\":"
                + "[{\"text\":\"abc\\u202Edef\"}]}]}}"), null);
        assertThat(bidi.getStatus()).isEqualTo(400);

        Response loneSurrogate = resource.create(body("{\"title\":\"x\",\"content\":{\"paragraphs\":[{\"runs\":"
                + "[{\"text\":\"a\\ud800b\"}]}]}}"), null);
        assertThat(loneSurrogate.getStatus()).isEqualTo(400);

        Response empty = resource.create(body("{\"title\":\"x\",\"content\":{\"paragraphs\":[{\"runs\":"
                + "[{\"text\":\"\\u200b \"}]}]}}"), null);
        assertThat(json(empty).getJsonObject("fields").getString("content")).isEqualTo("must contain visible text");

        Response unknown = resource.create(body("{\"title\":\"x\",\"html\":\"<b>\",\"content\":{\"paragraphs\":[]}}"), null);
        assertThat(json(unknown).getJsonObject("fields").getString("html")).isEqualTo("unknown key");

        assertThat(resource.create(body("not json"), null).getStatus()).isEqualTo(400);
        assertThat(resource.create(body("[1]"), null).getStatus()).isEqualTo(400);
        StringBuilder deep = new StringBuilder();
        deep.append("[".repeat(100_000)).append("]".repeat(100_000));
        assertThat(resource.create(body("{\"title\":\"x\",\"content\":" + deep + "}"), null).getStatus()).isEqualTo(400);
        assertThat(service.messages()).isEmpty();
    }

    @Test
    void validateNormalizesAndWarns() {
        Response response = resource.validate(body("{\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"a\\u0000b"
                + "\\u200b \\uD83C\\uDF89\"},{\"text\":\"c\",\"bold\":false}]}]}}"));
        assertThat(response.getStatus()).isEqualTo(200);
        JsonObject json = json(response);
        assertThat(json.getJsonObject("content").toString())
                .isEqualTo("{\"version\":1,\"paragraphs\":[{\"runs\":[{\"text\":\"ab 🎉c\"}]}]}");
        assertThat(json.getJsonArray("warnings").getJsonObject(0).getJsonArray("characters").getString(0))
                .isEqualTo("🎉");
    }

    @Test
    void theWidgetOnAPageShowsTheMessageInTheKindleImage() throws Exception {
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(token)).getId();
        JsonObject message = create(WELCOME);
        targets.createPage(targetId, "Start", List.of(new WidgetData(null, MessageWidget.ID, 0, 0, 12, 6,
                "{\"mode\":\"fixed\",\"message\":\"" + message.getString("id") + "\"}")));
        byte[] withMessage = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png();

        resource.patch(message.getString("id"), body("{\"enabled\":false}"), null);
        byte[] without = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png();

        BufferedImage on = ImageIO.read(new ByteArrayInputStream(withMessage));
        BufferedImage off = ImageIO.read(new ByteArrayInputStream(without));
        assertThat(on.getWidth()).isEqualTo(1072);
        assertThat(on.getHeight()).isEqualTo(1448);
        int widgetBottom = 1412 * 6 / 16;
        assertThat(dark(on, 0, widgetBottom)).isGreaterThan(5000);
        assertThat(dark(off, 0, widgetBottom)).isZero();
        assertThat(grays(on)).hasSizeLessThanOrEqualTo(16);
    }

    @Test
    void theWidgetConfigurationOffersTheStoredMessagesAndTags() {
        JsonObject message = create(WELCOME);
        WidgetType type = registry.widgetType(MessageWidget.ID).orElseThrow();
        ConfigField field = type.configSchema().field("message").orElseThrow();
        assertThat(field.options()).extracting(option -> option.value()).containsExactly("", message.getString("id"));
        assertThat(type.configSchema().field("tags").orElseThrow().options()).extracting(option -> option.value())
                .containsExactly("gruss", "morgen");
        assertThat(type.configSchema().validate(Json.createObjectBuilder().add("mode", "tags")
                .add("tags", Json.createArrayBuilder().add("gruss")).build())).isEmpty();
    }

    @Test
    void schedulesAreEvaluatedInTheTargetsTimeZone() throws Exception {
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Küche"), cipher.encrypt(token)).getId();
        create("{\"title\":\"Morgen\",\"schedule\":{\"start\":\"06:00\",\"end\":\"09:00\"},"
                + "\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"Guten Morgen\",\"size\":\"XL\"}]}]}}");
        targets.createPage(targetId, "Start", List.of(new WidgetData(null, MessageWidget.ID, 0, 0, 12, 6, "{}")));

        TestClock.set(Instant.parse("2026-12-07T06:30:00Z")); // 07:30 Berlin
        BufferedImage morning = ImageIO.read(new ByteArrayInputStream(
                kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png()));
        TestClock.set(Instant.parse("2026-12-07T08:30:00Z")); // 09:30 Berlin
        BufferedImage later = ImageIO.read(new ByteArrayInputStream(
                kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png()));
        assertThat(dark(morning, 0, 500)).isGreaterThan(2000);
        assertThat(dark(later, 0, 500)).isZero();
    }

    @Test
    void theDraftPreviewUsesTheRealRendererAtTheWidgetSize() throws Exception {
        Response response = resource.draftPreview(body("{\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":"
                + "\"Hallo 🎉 ♥\",\"size\":\"XL\"}]}]},\"w\":6,\"h\":4,\"locale\":\"en-GB\","
                + "\"config\":{\"align\":\"center\",\"border\":true}}"), "2026-12-07T06:30:00Z");
        assertThat(response.getStatus()).as(String.valueOf(response.getEntity())).isEqualTo(200);
        assertThat(response.getMediaType().toString()).isEqualTo("image/png");
        assertThat(response.getHeaderString(MessagesResource.UNSUPPORTED_HEADER)).isEqualTo("U+1F389");
        BufferedImage image = ImageIO.read(new ByteArrayInputStream((byte[]) response.getEntity()));
        // 6 x 4 cells of the default target: 536 x 353 pixels
        assertThat(image.getWidth()).isEqualTo(536);
        assertThat(image.getHeight()).isEqualTo(353);
        assertThat(dark(image, 0, image.getHeight())).isGreaterThan(1000);
        assertThat(response.getHeaderString(MessagesResource.MARKS_TRIMMED_HEADER)).isNull();

        // a mark flood (VS16 inside the cluster) is trimmed for the preview; the editor learns it from a header
        Response flood = resource.draftPreview(body("{\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"a"
                + "\\u0301\\u0301\\u0301\\u0301\\ufe0f\\u0301\\u0301\"}]}]}}"), null);
        assertThat(flood.getStatus()).isEqualTo(200);
        assertThat(flood.getHeaderString(MessagesResource.MARKS_TRIMMED_HEADER)).isEqualTo("4");

        Response invalid = resource.draftPreview(body("{\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"x\","
                + "\"color\":\"red\"}]}]},\"w\":13}"), null);
        assertThat(invalid.getStatus()).isEqualTo(400);
        assertThat(json(invalid).getJsonObject("fields").keySet())
                .contains("content.paragraphs[0].runs[0].color", "w");
        assertThat(resource.draftPreview(body("{\"targetId\":\"nope\"}"), null).getStatus()).isEqualTo(404);
        assertThat(resource.draftPreview(body("{\"config\":{\"size\":\"huge\"}}"), null).getStatus()).isEqualTo(400);
    }

    @Test
    void theSavedPreviewRendersAStoredMessage() throws Exception {
        JsonObject message = create(WELCOME);
        Response response = resource.savedPreview(message.getString("id"), "12", "3", null, null);
        assertThat(response.getStatus()).isEqualTo(200);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream((byte[]) response.getEntity()));
        assertThat(image.getWidth()).isEqualTo(1072);
        assertThat(dark(image, 0, image.getHeight())).isGreaterThan(1000);
        assertThat(resource.savedPreview(message.getString("id"), "0", "3", null, null).getStatus()).isEqualTo(400);
    }

    static int dark(BufferedImage image, int fromY, int toY) {
        int count = 0;
        for (int y = fromY; y < Math.min(toY, image.getHeight()); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getRGB(x, y) & 0xFF) < 128) {
                    count++;
                }
            }
        }
        return count;
    }

    static Set<Integer> grays(BufferedImage image) {
        Set<Integer> grays = new TreeSet<>();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                grays.add(image.getRGB(x, y) & 0xFF);
            }
        }
        return grays;
    }
}
