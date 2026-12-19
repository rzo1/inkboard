package dev.inkboard.messages.component;

import static dev.inkboard.messages.component.MessagesComponentTest.body;
import static dev.inkboard.messages.component.MessagesComponentTest.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.person.PersonData;
import dev.inkboard.core.person.PersonService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.messages.MessagesModule;
import dev.inkboard.messages.store.Message;
import dev.inkboard.messages.store.MessageService;
import dev.inkboard.messages.web.MessagesResource;
import dev.inkboard.messages.widget.MessageWidget;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.FieldType;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.person.PersonUsage;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.core.module.ModuleRegistry;
import jakarta.inject.Inject;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.ws.rs.core.Response;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Addressee persons of messages inside the real core: the REST field with its validation
 * ({@code unknown_person}), the join table with its foreign keys, the person markers in the Kindle image
 * and the previews, the widget's person filter, and the person deletion (usage dialog, hook, cascade):
 * the message stays and renders without the marker.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class MessagesAddresseeComponentTest extends MessagesComponentTestBase {

    /** A short centered text: the left edge of a wide widget stays empty unless a marker is drawn there. */
    private static final String HELLO = "\"content\":{\"paragraphs\":[{\"align\":\"center\",\"runs\":"
            + "[{\"text\":\"Hallo\",\"size\":\"L\"}]}]}";

    @Inject
    private MessagesResource resource;

    @Inject
    private MessageService service;

    @Inject
    private PersonService persons;

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private SecretCipher cipher;

    @Inject
    private ModuleRegistry registry;

    @Inject
    private Jdbc jdbc;

    private Person anna;
    private Person ben;

    @BeforeEach
    void clean() {
        TestClock.reset();
        jdbc.update("DELETE FROM messages_message");
        for (Person person : persons.persons()) {
            persons.delete(person.id(), PersonDeletionPolicy.MOVE_TO_SHARED);
        }
        anna = persons.create(new PersonData("Anna", "AN", new PersonMarker(0, PersonMarker.Style.SOLID), null, true));
        ben = persons.create(new PersonData("Ben", "BE", new PersonMarker(6, PersonMarker.Style.SOLID), null, true));
    }

    private JsonObject create(String json) {
        Response response = resource.create(body(json), null);
        assertThat(response.getStatus()).as(String.valueOf(response.getEntity())).isEqualTo(201);
        return json(response);
    }

    private static List<String> ids(JsonObject message) {
        return message.getJsonArray("addressees").getValuesAs(JsonString.class).stream().map(JsonString::getString)
                .toList();
    }

    @Test
    void addresseesAreStoredValidatedAndReturned() {
        JsonObject created = create("{\"title\":\"Für beide\",\"addressees\":[\"" + ben.id() + "\",\"" + anna.id()
                + "\",\"" + anna.id() + "\"]," + HELLO + "}");
        assertThat(ids(created)).containsExactly(String.valueOf(anna.id()), String.valueOf(ben.id()));
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM messages_addressee WHERE message_id = ?", row -> row.getInt(1),
                created.getString("id"))).contains(2);

        // without the field: for everybody
        assertThat(ids(create("{\"title\":\"Alle\"," + HELLO + "}"))).isEmpty();

        // a person that does not exist: 400 unknown_person, nothing stored
        Response unknown = resource.create(body("{\"title\":\"x\",\"addressees\":[\"99999\"]," + HELLO + "}"), null);
        assertThat(unknown.getStatus()).isEqualTo(400);
        assertThat(json(unknown).getString("code")).isEqualTo("unknown_person");
        assertThat(json(unknown).getJsonObject("fields").getString("addressees")).contains("99999");
        assertThat(service.messages()).hasSize(2);

        // malformed: validation_failed
        for (String bad : List.of("\"1\"", "[\"abc\"]", "[\"-1\"]", "[1.5]", "[{}]", "[\"shared\"]")) {
            Response response = resource.create(body("{\"title\":\"x\",\"addressees\":" + bad + "," + HELLO + "}"),
                    null);
            assertThat(response.getStatus()).as(bad).isEqualTo(400);
            assertThat(json(response).getString("code")).as(bad).isEqualTo("validation_failed");
        }

        // update: replace the addressees, and an unknown one on update
        String id = created.getString("id");
        int version = created.getInt("version");
        Response updated = resource.update(id, body("{\"version\":" + version + ",\"title\":\"Nur Ben\",\"addressees\":["
                + ben.id() + "]," + HELLO + "}"), null);
        assertThat(updated.getStatus()).as(String.valueOf(updated.getEntity())).isEqualTo(200);
        assertThat(ids(json(updated))).containsExactly(String.valueOf(ben.id()));
        assertThat(json(updated).getInt("version")).isGreaterThan(version);
        Response unknownOnUpdate = resource.update(id, body("{\"version\":" + json(updated).getInt("version")
                + ",\"title\":\"x\",\"addressees\":[\"424242\"]," + HELLO + "}"), null);
        assertThat(json(unknownOnUpdate).getString("code")).isEqualTo("unknown_person");
        assertThat(service.find(id).orElseThrow().addressees()).containsExactly(ben.id());
    }

    @Test
    void theForeignKeysRefuseUnknownPersonsAndCascade() {
        Message message = service.create(new Message.Data("x", dev.inkboard.messages.doc.RichDocument.plain("Hi",
                dev.inkboard.messages.doc.Align.LEFT, dev.inkboard.messages.doc.TextSize.M), true, List.of(),
                List.of(anna.id()), dev.inkboard.messages.schedule.Schedule.ALWAYS));
        // the service maps the FK violation of a person that is gone to UnknownPersonException
        assertThatThrownBy(() -> service.create(new Message.Data("y", message.content(), true, List.of(),
                List.of(777_777L), dev.inkboard.messages.schedule.Schedule.ALWAYS)))
                .hasStackTraceContaining("UnknownPersonException");
        assertThat(service.messages()).hasSize(1);
        // deleting the person row directly (no hook): the cascade removes the addressee, the message stays
        jdbc.update("DELETE FROM core_person WHERE id = ?", anna.id());
        assertThat(service.find(message.id()).orElseThrow().addressees()).isEmpty();
    }

    @Test
    void theWidgetDrawsTheMarkerAndDeletingThePersonKeepsTheMessage() throws Exception {
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(token)).getId();
        JsonObject message = create("{\"title\":\"Für Anna\",\"addressees\":[\"" + anna.id() + "\"]," + HELLO + "}");
        String fixed = "\"mode\":\"fixed\",\"message\":\"" + message.getString("id") + "\"";
        // two widgets 12 x 3 (wide: markers in a column on the left), with and without the marker
        targets.createPage(targetId, "Start", List.of(
                new WidgetData(null, MessageWidget.ID, 0, 0, 12, 3, "{" + fixed + "}"),
                new WidgetData(null, MessageWidget.ID, 0, 3, 12, 3, "{" + fixed + ",\"showAddressee\":false}")));
        int rowHeight = 1412 * 3 / 16;

        BufferedImage before = png(kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png());
        assertThat(dark(before, 0, 60, 0, rowHeight)).as("marker in the first widget").isGreaterThan(300);
        assertThat(dark(before, 0, 60, rowHeight, 2 * rowHeight)).as("showAddressee=false").isZero();
        assertThat(dark(before, 0, 1072, 0, rowHeight)).isGreaterThan(dark(before, 0, 60, 0, rowHeight) + 1000);

        // the usage dialog lists the message
        List<PersonUsage> usage = persons.usage(anna.id());
        assertThat(usage).filteredOn(u -> u.moduleId().equals(MessagesModule.ID)).singleElement()
                .satisfies(u -> {
                    assertThat(u.count()).isEqualTo(1);
                    assertThat(u.what().get(Locale.GERMAN)).contains("Nachrichten");
                });
        assertThat(persons.usage(ben.id())).noneMatch(u -> u.moduleId().equals(MessagesModule.ID));

        persons.delete(anna.id(), PersonDeletionPolicy.DELETE_ITEMS);

        Message after = service.find(message.getString("id")).orElseThrow();
        assertThat(after.addressees()).isEmpty();
        assertThat(after.enabled()).isTrue();
        BufferedImage later = png(kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png());
        assertThat(dark(later, 0, 60, 0, rowHeight)).as("no marker any more").isZero();
        assertThat(dark(later, 0, 1072, 0, rowHeight)).as("the message still renders").isGreaterThan(1000);
    }

    @Test
    void thePersonFilterSelectsMessagesAddressedToThePersons() throws Exception {
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Küche"), cipher.encrypt(token)).getId();
        create("{\"title\":\"Für Ben\",\"addressees\":[\"" + ben.id() + "\"]," + HELLO + "}");
        targets.createPage(targetId, "Start", List.of(
                new WidgetData(null, MessageWidget.ID, 0, 0, 12, 3, "{\"persons\":[\"" + anna.id() + "\"]}"),
                new WidgetData(null, MessageWidget.ID, 0, 3, 12, 3, "{\"persons\":[\"" + ben.id() + "\"]}")));
        int rowHeight = 1412 * 3 / 16;
        BufferedImage image = png(kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png());
        assertThat(dark(image, 0, 1072, 0, rowHeight)).as("Anna's widget").isZero();
        assertThat(dark(image, 0, 1072, rowHeight, 2 * rowHeight)).as("Ben's widget").isGreaterThan(1000);

        WidgetType type = registry.widgetType(MessageWidget.ID).orElseThrow();
        assertThat(type.configSchema().field("persons").orElseThrow().type()).isEqualTo(FieldType.PERSONS);
        assertThat(type.configSchema().field("showAddressee").orElseThrow().type()).isEqualTo(FieldType.BOOLEAN);
    }

    @Test
    void previewsShowTheAddressees() throws Exception {
        Response draft = resource.draftPreview(body("{" + HELLO + ",\"w\":12,\"h\":3,\"addressees\":[\"" + ben.id()
                + "\"]}"), null);
        assertThat(draft.getStatus()).as(String.valueOf(draft.getEntity())).isEqualTo(200);
        BufferedImage image = png((byte[]) draft.getEntity());
        assertThat(dark(image, 0, 60, 0, image.getHeight())).isGreaterThan(100);

        Response unknown = resource.draftPreview(body("{" + HELLO + ",\"addressees\":[\"99999\"]}"), null);
        assertThat(json(unknown).getString("code")).isEqualTo("unknown_person");

        JsonObject saved = create("{\"title\":\"Für Anna\",\"addressees\":[\"" + anna.id() + "\"]," + HELLO + "}");
        Response preview = resource.savedPreview(saved.getString("id"), "12", "3", null, null);
        assertThat(dark(png((byte[]) preview.getEntity()), 0, 60, 0, 300)).isGreaterThan(300);
    }

    private static BufferedImage png(byte[] bytes) throws java.io.IOException {
        return ImageIO.read(new ByteArrayInputStream(bytes));
    }

    /** Dark pixels (gray below 128) in the rectangle {@code [x0, x1) x [y0, y1)}. */
    static int dark(BufferedImage image, int x0, int x1, int y0, int y1) {
        int count = 0;
        for (int y = y0; y < Math.min(y1, image.getHeight()); y++) {
            for (int x = x0; x < Math.min(x1, image.getWidth()); x++) {
                if ((image.getRGB(x, y) & 0xFF) < 128) {
                    count++;
                }
            }
        }
        return count;
    }
}
