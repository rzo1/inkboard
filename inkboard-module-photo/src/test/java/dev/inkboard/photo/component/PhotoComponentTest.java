package dev.inkboard.photo.component;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.backup.BackupService;
import dev.inkboard.core.db.ModuleMigrator;
import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.person.PersonData;
import dev.inkboard.core.person.PersonService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.photo.Fixtures;
import dev.inkboard.photo.image.Exif;
import dev.inkboard.photo.store.PhotoService;
import dev.inkboard.photo.web.PhotoResource;
import dev.inkboard.photo.web.PhotoUploadEndpoint;
import dev.inkboard.photo.widget.PhotoWidget;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.spi.web.UploadEndpoint;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.ws.rs.core.Response;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;
import javax.imageio.ImageIO;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Wiring, REST resource and database of the photo module inside the real core: discovery and migration, upload with
 * all rejections, metadata edits with optimistic locking, thumbnails, previews through the core's pipeline, the
 * widget in the Kindle image, person deletion, deletion of the bytes and the backup.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class PhotoComponentTest extends PhotoComponentTestBase {

    @Inject
    private ModuleRegistry registry;

    @Inject
    private ModuleMigrator migrator;

    @Inject
    private Jdbc jdbc;

    @Inject
    private PhotoResource resource;

    @Inject
    private PhotoService service;

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private SecretCipher cipher;

    @Inject
    private PersonService persons;

    @Inject
    private BackupService backups;

    @Inject
    private Instance<UploadEndpoint> uploadEndpoints;

    @BeforeEach
    void clean() {
        TestClock.reset();
        jdbc.update("DELETE FROM photo_photo");
        // through the resource, so a settings cache cannot keep the values of an earlier test
        assertThat(resource.putSettings(body("{\"maxUploadMb\":25,\"maxMegapixels\":50}")).getStatus())
                .isEqualTo(200);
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

    private Response upload(String fixture) {
        return resource.upload(Fixtures.bytes(fixture), "image/jpeg", null, null);
    }

    private JsonObject uploaded(String fixture) {
        Response response = upload(fixture);
        assertThat(response.getStatus()).as(String.valueOf(response.getEntity())).isEqualTo(201);
        return json(response);
    }

    private static byte[] body(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void theModuleItsWidgetAndItsUploadEndpointAreDiscoveredAndMigrated() {
        assertThat(registry.moduleIds()).contains("core", "photo");
        assertThat(registry.widgetTypesOf("photo")).extracting(WidgetType::id).containsExactly("photo.daily");
        assertThat(migrator.lastRun()).containsEntry("photo", 2);
        assertThat(uploadEndpoints.stream().map(UploadEndpoint::path).toList())
                .contains("/api/admin/photo/photos").contains(PhotoUploadEndpoint.PATH);
        assertThat(uploadEndpoints.stream().filter(e -> e.path().equals(PhotoUploadEndpoint.PATH)).findFirst()
                .orElseThrow().maxBytes()).isEqualTo(25L * 1024 * 1024);
    }

    @Test
    void anUploadIsNormalizedStrippedAndStoredInTheDatabase() {
        JsonObject photo = uploaded("orient6-gps.jpg");

        assertThat(photo.getInt("width")).isEqualTo(200);
        assertThat(photo.getInt("height")).isEqualTo(400);
        assertThat(photo.getString("takenOn")).isEqualTo("2025-08-15");
        assertThat(photo.getBoolean("enabled")).isTrue();
        assertThat(photo.getString("caption")).isEmpty();
        assertThat(photo.getJsonObject("focal").getJsonNumber("x").doubleValue()).isEqualTo(0.5);
        String id = photo.getString("id");
        assertThat(photo.getString("thumbUrl")).isEqualTo("/api/admin/photo/photos/" + id + "/thumb.jpg?v="
                + photo.getInt("version"));

        byte[] master = service.master(id).orElseThrow();
        assertThat(Exif.read(master)).isEqualTo(Exif.NONE);
        assertThat(new String(master, StandardCharsets.ISO_8859_1)).doesNotContain("Exif", "Inkboard Test");
        assertThat(photo.getInt("bytes")).isEqualTo(master.length);
        assertThat(array(resource.list())).hasSize(1);

        Response thumb = resource.thumb(id);
        assertThat(thumb.getStatus()).isEqualTo(200);
        assertThat(thumb.getMediaType().toString()).isEqualTo("image/jpeg");
        assertThat(new String((byte[]) thumb.getEntity(), StandardCharsets.ISO_8859_1)).doesNotContain("Exif");
    }

    @Test
    void unsupportedBrokenAndHugeUploadsAreRefusedWithClearCodes() {
        // only JPEG, decided from the bytes: the Content-Type a browser sends does not count
        assertError(upload("rejected/sample.heic"), 415, "heic_unsupported");
        assertError(upload("rejected/alpha.png"), 415, "unsupported_format");
        assertError(resource.upload(Fixtures.bytes("rejected/alpha.png"), "image/png", null, null), 415,
                "unsupported_format");
        assertError(upload("rejected/photo.webp"), 415, "unsupported_format");
        assertError(upload("rejected/anim.gif"), 415, "unsupported_format");
        assertError(upload("rejected/not-an-image.txt"), 415, "unsupported_format");
        assertError(upload("bomb.jpg"), 400, "too_many_pixels");
        assertError(resource.upload(new byte[0], "image/jpeg", null, null), 400, "empty_upload");
        byte[] plain = Fixtures.bytes("plain.jpg");
        assertError(resource.upload(java.util.Arrays.copyOf(plain, plain.length / 2), "image/jpeg", null, null),
                400, "corrupt_image");
        assertError(resource.upload(java.util.Arrays.copyOf(plain, 25), "image/jpeg", null, null), 400,
                "corrupt_image");
        assertError(resource.upload(plain, "image/jpeg", null, "maybe"), 400, "validation_failed");

        // the size limit is a setting
        Response settings = resource.putSettings(body("{\"maxUploadMb\":1,\"maxMegapixels\":20}"));
        assertThat(settings.getStatus()).isEqualTo(200);
        assertThat(json(settings).getInt("maxUploadMb")).isEqualTo(1);
        assertError(resource.upload(noiseJpeg(1000, 1000), "image/jpeg", null, null), 413, "too_large");
        assertThat(uploadEndpoints.stream().filter(e -> e.path().equals(PhotoUploadEndpoint.PATH)).findFirst()
                .orElseThrow().maxBytes()).isEqualTo(1024L * 1024);
        assertError(resource.putSettings(body("{\"maxUploadMb\":0}")), 400, "validation_failed");
        assertThat(array(resource.list())).isEmpty();
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM photo_data", row -> row.getInt(1))).contains(0);
    }

    @Test
    void cmykYcckGrayAndProgressiveJpegsAreAcceptedWhateverTheContentTypeSays() {
        for (String name : new String[] {"cmyk.jpg", "ycck.jpg", "gray.jpg", "progressive.jpg"}) {
            Response response = resource.upload(Fixtures.bytes(name), "image/jpeg", null, null);
            assertThat(response.getStatus()).as(name + ": " + response.getEntity()).isEqualTo(201);
            assertThat(json(response).getInt("width")).isEqualTo(320);
        }
        // a JPEG is a JPEG, also when the browser calls it something else (or nothing)
        assertThat(resource.upload(Fixtures.bytes("plain.jpg"), "text/plain", null, null).getStatus()).isEqualTo(201);
        assertThat(resource.upload(Fixtures.bytes("plain.jpg"), null, null, null).getStatus()).isEqualTo(201);
        assertThat(array(resource.list())).hasSize(6);
    }

    static byte[] noiseJpeg(int w, int h) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(1);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                image.setRGB(x, y, random.nextInt(0x1000000));
            }
        }
        byte[] jpeg = Fixtures.jpeg(image, 1.0f, false);
        assertThat(jpeg.length).isGreaterThan(1024 * 1024);
        return jpeg;
    }

    private static void assertError(Response response, int status, String code) {
        assertThat(response.getStatus()).as(String.valueOf(response.getEntity())).isEqualTo(status);
        assertThat(json(response).getString("code")).isEqualTo(code);
    }

    @Test
    void metadataIsEditedWithOptimisticLocking() {
        Person anna = persons.create(new PersonData("Anna", "AN", new PersonMarker(3, PersonMarker.Style.SOLID), null,
                true));
        JsonObject photo = uploaded("plain.jpg");
        String id = photo.getString("id");

        Response updated = resource.update(id, body("{\"version\":" + photo.getInt("version") + ","
                + "\"caption\":\"  Am  Neckar \",\"takenOn\":\"2024-07-01\",\"album\":\"Sommer\","
                + "\"tags\":[\"Fluss\",\"fluss\",\"Abend\"],\"persons\":[" + anna.id() + "],"
                + "\"focal\":{\"x\":0.25,\"y\":0.75}}"));
        assertThat(updated.getStatus()).as(String.valueOf(updated.getEntity())).isEqualTo(200);
        JsonObject edited = json(updated);
        assertThat(edited.getString("caption")).isEqualTo("Am Neckar");
        assertThat(edited.getString("takenOn")).isEqualTo("2024-07-01");
        assertThat(edited.getString("album")).isEqualTo("Sommer");
        assertThat(edited.getJsonArray("tags").getValuesAs(jakarta.json.JsonString.class))
                .extracting(jakarta.json.JsonString::getString).containsExactly("fluss", "abend");
        assertThat(edited.getJsonArray("persons").getJsonNumber(0).longValue()).isEqualTo(anna.id());
        assertThat(edited.getJsonObject("focal").getJsonNumber("y").doubleValue()).isEqualTo(0.75);
        assertThat(edited.getInt("version")).isGreaterThan(photo.getInt("version"));
        assertThat(array(resource.albums()).getString(0)).isEqualTo("Sommer");
        assertThat(array(resource.tags())).hasSize(2);

        // stale version: 409 with the current state
        Response stale = resource.update(id, body("{\"version\":" + photo.getInt("version") + ",\"caption\":\"x\"}"));
        assertThat(stale.getStatus()).isEqualTo(409);
        assertThat(json(stale).getJsonObject("current").getString("caption")).isEqualTo("Am Neckar");

        assertError(resource.update(id, body("{\"version\":" + edited.getInt("version") + ",\"persons\":[999999]}")),
                400, "unknown_person");
        assertError(resource.update(id, body("{\"version\":" + edited.getInt("version") + ",\"focal\":{\"x\":2,"
                + "\"y\":0}}")), 400, "validation_failed");
        assertError(resource.update(id, body("{\"version\":" + edited.getInt("version") + ",\"caption\":\"a\\u202Eb\"}")),
                400, "validation_failed");
        assertError(resource.update(id, body("{\"caption\":\"x\"}")), 400, "validation_failed");
        assertError(resource.update(id, body("{\"version\":0,\"bogus\":1}")), 400, "validation_failed");

        Response off = resource.patch(id, body("{\"enabled\":false}"));
        assertThat(json(off).getBoolean("enabled")).isFalse();
        assertError(resource.get("00000000-0000-4000-8000-000000000000"), 404, "not_found");
    }

    /** Mean gray of a rectangle given in fractions of the picture (0..1). */
    private static double meanAt(BufferedImage image, double x0, double y0, double x1, double y1) {
        return mean(image, (int) (x0 * image.getWidth()), (int) (y0 * image.getHeight()),
                (int) (x1 * image.getWidth()), (int) (y1 * image.getHeight()));
    }

    private static BufferedImage gray(byte[] jpeg) throws Exception {
        BufferedImage color = ImageIO.read(new ByteArrayInputStream(jpeg));
        BufferedImage gray = new BufferedImage(color.getWidth(), color.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        gray.getGraphics().drawImage(color, 0, 0, null);
        return gray;
    }

    @Test
    void aPhotoIsTurnedWithItsFocalPointThumbnailAndKindleImage() throws Exception {
        // upright 200 x 400 with the dark block in the top right quarter
        JsonObject photo = uploaded("orient6-gps.jpg");
        String id = photo.getString("id");
        Response focal = resource.update(id, body("{\"version\":" + photo.getInt("version") + ",\"caption\":\"Turm\","
                + "\"focal\":{\"x\":0.75,\"y\":0.25}}"));
        assertThat(focal.getStatus()).isEqualTo(200);
        JsonObject before = json(focal);
        assertThat(meanAt(gray(service.master(id).orElseThrow()), 0.6, 0.03, 0.95, 0.22)).as("block top right")
                .isLessThan(60);

        // the Kindle image of a fixed-photo widget is cached; turning the photo must evict it
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(token)).getId();
        targets.createPage(targetId, "Foto", List.of(new WidgetData(null, PhotoWidget.ID, 0, 0, 12, 16,
                "{\"mode\":\"fixed\",\"fit\":\"fit\",\"photo\":\"" + id + "\",\"showCaption\":false,"
                        + "\"showPersons\":false}")));
        BufferedImage portrait = ImageIO.read(new ByteArrayInputStream(kindle.fetch(targetId, token, Telemetry.NONE,
                null).orElseThrow().png()));
        assertThat(meanAt(portrait, 0.6, 0.05, 0.75, 0.2)).as("Kindle: block top right").isLessThan(60);

        Response turned = resource.rotate(id, body("{\"version\":" + before.getInt("version") + ",\"degrees\":90}"));
        assertThat(turned.getStatus()).as(String.valueOf(turned.getEntity())).isEqualTo(200);
        JsonObject after = json(turned);
        assertThat(after.getInt("width")).isEqualTo(400);
        assertThat(after.getInt("height")).isEqualTo(200);
        assertThat(after.getInt("version")).isGreaterThan(before.getInt("version"));
        assertThat(after.getString("caption")).isEqualTo("Turm");
        // (0.75, 0.25) turned clockwise is (0.75, 0.75)
        assertThat(after.getJsonObject("focal").getJsonNumber("x").doubleValue()).isEqualTo(0.75);
        assertThat(after.getJsonObject("focal").getJsonNumber("y").doubleValue()).isEqualTo(0.75);
        assertThat(after.getString("thumbUrl")).isNotEqualTo(before.getString("thumbUrl"))
                .endsWith("/thumb.jpg?v=" + after.getInt("version"));
        byte[] master = service.master(id).orElseThrow();
        assertThat(after.getInt("bytes")).isEqualTo(master.length);
        assertThat(Exif.read(master)).isEqualTo(Exif.NONE);
        BufferedImage turnedMaster = gray(master);
        assertThat(turnedMaster.getWidth()).isEqualTo(400);
        assertThat(meanAt(turnedMaster, 0.8, 0.6, 0.97, 0.95)).as("block bottom right").isLessThan(60);
        assertThat(meanAt(turnedMaster, 0.6, 0.05, 0.95, 0.4)).as("top right light").isGreaterThan(160);
        BufferedImage thumb = gray((byte[]) resource.thumb(id).getEntity());
        assertThat(thumb.getWidth()).isEqualTo(400);
        assertThat(thumb.getHeight()).isEqualTo(200);
        assertThat(meanAt(thumb, 0.8, 0.6, 0.97, 0.95)).as("thumb: block bottom right").isLessThan(60);

        BufferedImage landscape = ImageIO.read(new ByteArrayInputStream(kindle.fetch(targetId, token, Telemetry.NONE,
                null).orElseThrow().png()));
        assertThat(meanAt(landscape, 0.6, 0.05, 0.75, 0.2)).as("Kindle: not the old picture").isGreaterThan(160);

        // stale version: 409 with the current photo, nothing turned
        Response stale = resource.rotate(id, body("{\"version\":" + before.getInt("version") + ",\"degrees\":90}"));
        assertThat(stale.getStatus()).isEqualTo(409);
        assertThat(json(stale).getJsonObject("current").getInt("width")).isEqualTo(400);
        assertThat(json(resource.get(id)).getInt("width")).isEqualTo(400);

        assertError(resource.rotate(id, body("{\"version\":" + after.getInt("version") + ",\"degrees\":45}")), 400,
                "validation_failed");
        assertError(resource.rotate(id, body("{\"version\":" + after.getInt("version") + "}")), 400,
                "validation_failed");
        assertError(resource.rotate(id, body("{\"degrees\":90}")), 400, "validation_failed");
        assertError(resource.rotate(id, body("{\"version\":" + after.getInt("version") + ",\"degrees\":90,"
                + "\"x\":1}")), 400, "validation_failed");
        assertError(resource.rotate("00000000-0000-4000-8000-000000000000", body("{\"version\":0,\"degrees\":90}")),
                404, "not_found");

        // three quarter turns more: upright again, focal point back where it was
        Response back = resource.rotate(id, body("{\"version\":" + after.getInt("version") + ",\"degrees\":270}"));
        assertThat(back.getStatus()).isEqualTo(200);
        assertThat(json(back).getInt("width")).isEqualTo(200);
        assertThat(json(back).getJsonObject("focal").getJsonNumber("x").doubleValue()).isEqualTo(0.75);
        assertThat(json(back).getJsonObject("focal").getJsonNumber("y").doubleValue()).isEqualTo(0.25);
        assertThat(meanAt(gray(service.master(id).orElseThrow()), 0.6, 0.03, 0.95, 0.22)).as("block top right again")
                .isLessThan(60);
    }

    @Test
    void thePreviewConvertsThePhotoForATargetAndWidgetSize() throws Exception {
        String id = uploaded("progressive.jpg").getString("id");
        Response preview = resource.preview(id, "6", "4", null, null, "2026-12-19T12:00:00+01:00", "fit", "atkinson",
                "high", "true", "false", null, null, "light");
        assertThat(preview.getStatus()).as(String.valueOf(preview.getEntity())).isEqualTo(200);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream((byte[]) preview.getEntity()));
        assertThat(image.getType()).isEqualTo(BufferedImage.TYPE_BYTE_GRAY);
        assertThat(image.getWidth()).isEqualTo(536);
        assertThat(grays(image)).hasSizeLessThanOrEqualTo(16).allMatch(v -> v % 17 == 0).contains(0, 255);

        assertError(resource.preview(id, "13", "4", null, null, null, null, null, null, null, null, null, null, null),
                400, "validation_failed");
        assertError(resource.preview(id, "6", "4", null, null, null, "zoom", null, null, null, null, null, null, null),
                400, "validation_failed");
        assertError(resource.preview(id, "6", "4", "no-such-target", null, null, null, null, null, null, null, null,
                null, null), 404, "not_found");
    }

    static Set<Integer> grays(BufferedImage image) {
        Set<Integer> values = new TreeSet<>();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                values.add(image.getRaster().getSample(x, y, 0));
            }
        }
        return values;
    }

    private static double mean(BufferedImage image, int x0, int y0, int x1, int y1) {
        double sum = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                sum += image.getRaster().getSample(x, y, 0);
            }
        }
        return sum / ((x1 - x0) * (y1 - y0));
    }

    @Test
    void theKindleImageShowsTheUprightPhotoCroppedAtItsFocalPoint() throws Exception {
        JsonObject photo = uploaded("orient6-gps.jpg");
        String id = photo.getString("id");
        // portrait master in a landscape widget: crop at the top, where the black block is (top right)
        assertThat(resource.update(id, body("{\"version\":" + photo.getInt("version")
                + ",\"focal\":{\"x\":0.5,\"y\":0}}")).getStatus()).isEqualTo(200);
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(token)).getId();
        targets.createPage(targetId, "Foto", List.of(new WidgetData(null, PhotoWidget.ID, 0, 0, 12, 8,
                "{\"mode\":\"fixed\",\"fit\":\"fill\",\"photo\":\"" + id + "\",\"showCaption\":false}")));

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(kindle.fetch(targetId, token, Telemetry.NONE, null)
                .orElseThrow().png()));
        assertThat(image.getWidth()).isEqualTo(1072);
        assertThat(image.getHeight()).isEqualTo(1448);
        assertThat(grays(image)).hasSizeLessThanOrEqualTo(16).allMatch(v -> v % 17 == 0);
        assertThat(mean(image, 600, 60, 1000, 450)).as("black block top right").isLessThan(40);
        assertThat(mean(image, 60, 60, 450, 450)).as("light background top left").isGreaterThan(170);

        // switched off: the widget shows the empty state instead of the photo
        resource.patch(id, body("{\"enabled\":false}"));
        BufferedImage off = ImageIO.read(new ByteArrayInputStream(kindle.fetch(targetId, token, Telemetry.NONE, null)
                .orElseThrow().png()));
        assertThat(mean(off, 600, 60, 1000, 450)).isGreaterThan(200);
    }

    @Test
    void deletingAPersonKeepsThePhotosAndDeletingAPhotoRemovesItsBytes() {
        Person ben = persons.create(new PersonData("Ben", "BE", new PersonMarker(9, PersonMarker.Style.SOLID), null,
                true));
        JsonObject photo = uploaded("plain.jpg");
        String id = photo.getString("id");
        resource.update(id, body("{\"version\":" + photo.getInt("version") + ",\"persons\":[" + ben.id() + "]}"));
        assertThat(persons.usage(ben.id())).anyMatch(usage -> usage.moduleId().equals("photo") && usage.count() == 1);

        persons.delete(ben.id(), PersonDeletionPolicy.DELETE_ITEMS);
        JsonObject after = json(resource.get(id));
        assertThat(after.getJsonArray("persons")).isEmpty();

        assertThat(resource.delete(id).getStatus()).isEqualTo(204);
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM photo_data WHERE photo_id = ?", row -> row.getInt(1), id))
                .contains(0);
        assertError(resource.thumb(id), 404, "not_found");
        assertError(resource.delete(id), 404, "not_found");
    }

    @Test
    void theBackupContainsThePhotoBytes() throws Exception {
        String id = uploaded("plain.jpg").getString("id");
        byte[] master = service.master(id).orElseThrow();
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        backups.writeGzip(gz, Instant.parse("2026-12-19T12:00:00Z"));
        String script;
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz.toByteArray()))) {
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertThat(script).contains("COPY photo_photo (", "COPY photo_data (photo_id, master, thumb) FROM stdin;",
                "-- schema photo: 1");
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < 32; i++) {
            hex.append(String.format("%02x", master[i] & 0xFF));
        }
        assertThat(script).contains(id + "\t\\\\x" + hex);
    }
}
