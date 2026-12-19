package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Photo of the day over HTTP against the packaged WAR: a color JPEG with EXIF orientation 6 and GPS is uploaded as a
 * raw body (session + CSRF; larger than the guard's general 1 MiB limit is fine for the upload path), the stored
 * picture has no metadata, the Kindle PNG shows the photo upright in 16 grays, the configured size limit is enforced
 * before the body is read, and the thumbnail and delete work.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PhotoIT {

    private static final String NEW_PASSWORD = "a-much-better-password";
    private static final String PHOTOS = "/api/admin/photo/photos";

    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String photoId;
    private static String targetId;
    private static String token;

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

    static byte[] fixture(String name) throws IOException {
        try (InputStream in = PhotoIT.class.getResourceAsStream("/photo/" + name)) {
            assertThat(in).as(name).isNotNull();
            return in.readAllBytes();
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

    static byte[] noiseJpeg(int w, int h) throws IOException {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(7);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                image.setRGB(x, y, random.nextInt(0x1000000));
            }
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(1.0f);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    static byte[] png(int w, int h) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    @Test
    @Order(1)
    void uploadsNeedASessionAndTheCsrfHeader() throws Exception {
        byte[] jpeg = fixture("orient6-gps.jpg");
        assertThat(server.client().postRaw(PHOTOS, "image/jpeg", jpeg, true).statusCode()).isEqualTo(401);
        HttpResponse<String> noCsrf = admin.postRaw(PHOTOS, "image/jpeg", jpeg, false);
        assertThat(noCsrf.statusCode()).isEqualTo(403);
        assertThat(ApiClient.json(noCsrf).getString("code")).isEqualTo("csrf_invalid");
        assertThat(array(admin.get(PHOTOS).body())).isEmpty();
    }

    @Test
    @Order(2)
    void aColorPhotoIsUploadedUprightAndWithoutMetadata() throws Exception {
        HttpResponse<String> upload = admin.postRaw(PHOTOS + "?album=Sommer", "image/jpeg", fixture("orient6-gps.jpg"),
                true);
        assertThat(upload.statusCode()).as(upload.body()).isEqualTo(201);
        JsonObject photo = ApiClient.json(upload);
        photoId = photo.getString("id");
        assertThat(photo.getInt("width")).isEqualTo(200);
        assertThat(photo.getInt("height")).isEqualTo(400);
        assertThat(photo.getString("album")).isEqualTo("Sommer");
        assertThat(photo.getString("takenOn")).isEqualTo("2025-08-15");

        HttpResponse<byte[]> thumb = admin.getBytes(PHOTOS + "/" + photoId + "/thumb.jpg");
        assertThat(thumb.statusCode()).isEqualTo(200);
        assertThat(thumb.headers().firstValue("Content-Type")).contains("image/jpeg");
        String raw = new String(thumb.body(), StandardCharsets.ISO_8859_1);
        assertThat(raw).doesNotContain("Exif", "GPS", "Inkboard Test", "Fixture Cam");
        BufferedImage picture = ImageIO.read(new ByteArrayInputStream(thumb.body()));
        assertThat(picture.getWidth()).isEqualTo(200);
        assertThat(picture.getHeight()).isEqualTo(400);
    }

    @Test
    @Order(3)
    void uploadsAboveTheGeneralBodyLimitPassAndTheConfiguredLimitIsEnforced() throws Exception {
        byte[] big = noiseJpeg(1000, 1000);
        assertThat(big.length).isGreaterThan(1024 * 1024);
        HttpResponse<String> accepted = admin.postRaw(PHOTOS, "image/jpeg", big, true);
        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(201);
        assertThat(admin.delete(PHOTOS + "/" + ApiClient.json(accepted).getString("id")).statusCode()).isEqualTo(204);

        assertThat(admin.put("/api/admin/photo/settings", object("{\"maxUploadMb\":1,\"maxMegapixels\":50}"))
                .statusCode()).isEqualTo(200);
        HttpResponse<String> refused = admin.postRaw(PHOTOS, "image/jpeg", big, true);
        assertThat(refused.statusCode()).isEqualTo(413);
        assertThat(ApiClient.json(refused).getString("code")).isEqualTo("too_large");
        assertThat(admin.put("/api/admin/photo/settings", object("{\"maxUploadMb\":25,\"maxMegapixels\":50}"))
                .statusCode()).isEqualTo(200);

        // CMYK JPEG needs the TwelveMonkeys JPEG plugin inside the WAR
        HttpResponse<String> cmyk = admin.postRaw(PHOTOS, "image/jpeg", fixture("cmyk.jpg"), true);
        assertThat(cmyk.statusCode()).as(cmyk.body()).isEqualTo(201);
        assertThat(ApiClient.json(cmyk).getInt("width")).isEqualTo(320);
        assertThat(admin.delete(PHOTOS + "/" + ApiClient.json(cmyk).getString("id")).statusCode()).isEqualTo(204);

        // only JPEG, decided from the bytes: PNG, WebP and HEIC are refused whatever the Content-Type says
        for (Object[] refusal : new Object[][] {{"image/heic", fixture("sample.heic"), "heic_unsupported"},
                {"image/webp", fixture("photo.webp"), "unsupported_format"},
                {"image/png", png(40, 30), "unsupported_format"},
                {"image/jpeg", png(40, 30), "unsupported_format"}}) {
            HttpResponse<String> response = admin.postRaw(PHOTOS, (String) refusal[0], (byte[]) refusal[1], true);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(415);
            assertThat(ApiClient.json(response).getString("code")).isEqualTo(refusal[2]);
            assertThat(ApiClient.json(response).getString("message")).contains("JPEG");
        }
        // a cut-off JPEG is a clean 400, not a server error
        byte[] jpeg = fixture("orient6-gps.jpg");
        HttpResponse<String> cut = admin.postRaw(PHOTOS, "image/jpeg", java.util.Arrays.copyOf(jpeg, jpeg.length / 2),
                true);
        assertThat(cut.statusCode()).as(cut.body()).isEqualTo(400);
        assertThat(ApiClient.json(cut).getString("code")).isEqualTo("corrupt_image");
        // a JPEG sent as text/plain is still a JPEG
        HttpResponse<String> plainType = admin.postRaw(PHOTOS, "text/plain", jpeg, true);
        assertThat(plainType.statusCode()).as(plainType.body()).isEqualTo(201);
        assertThat(admin.delete(PHOTOS + "/" + ApiClient.json(plainType).getString("id")).statusCode())
                .isEqualTo(204);
        assertThat(array(admin.get(PHOTOS).body())).hasSize(1);
    }

    @Test
    @Order(10)
    void theKindlePngShowsThePhotoOfTheDay() throws Exception {
        HttpResponse<String> target = admin.post("/api/admin/targets", Json.createObjectBuilder().add("name", "Flur")
                .build());
        assertThat(target.statusCode()).as(target.body()).isEqualTo(201);
        targetId = ApiClient.json(target).getString("id");
        token = ApiClient.json(target).getString("accessToken");

        JsonObject type = array(admin.get("/api/admin/widget-types").body()).stream().map(v -> (JsonObject) v)
                .filter(t -> "photo.daily".equals(t.getString("id"))).findFirst().orElseThrow();
        assertThat(type.getString("module")).isEqualTo("photo");
        assertThat(type.getJsonObject("name").getString("de")).isEqualTo("Foto des Tages");
        assertThat(type.getJsonObject("configSchema").toString()).contains(photoId);

        // the black block is top right in the upright picture: fit shows all of it in the widget's center
        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Foto")
                .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("type", "photo.daily").add("x", 0).add("y", 0).add("w", 12).add("h", 16)
                        .add("config", Json.createObjectBuilder().add("fit", "fit").add("showCaption", false)
                                .add("showPersons", false))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);

        HttpResponse<byte[]> image = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8));
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(PngInfo.of(image.body()).grays()).hasSizeLessThanOrEqualTo(16)
                .allMatch(value -> value % 17 == 0);
        BufferedImage kindle = ImageIO.read(new ByteArrayInputStream(image.body()));
        assertThat(kindle.getWidth()).isEqualTo(1072);
        assertThat(kindle.getHeight()).isEqualTo(1448);
        // the picture (200 x 400, scaled into the widget) is upright: its top right quarter is the dark block
        int left = (1072 - 700) / 2;
        assertThat(mean(kindle, left + 450, 150, left + 650, 330)).as("dark block top right").isLessThan(60);
        assertThat(mean(kindle, left + 50, 150, left + 250, 330)).as("light top left").isGreaterThan(160);
        assertThat(mean(kindle, left + 450, 1000, left + 650, 1200)).as("light bottom").isGreaterThan(160);
    }

    static double mean(BufferedImage image, int x0, int y0, int x1, int y1) {
        double sum = 0;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                sum += image.getRaster().getSample(x, y, 0);
            }
        }
        return sum / ((x1 - x0) * (y1 - y0));
    }

    @Test
    @Order(15)
    void aPhotoIsTurnedOverHttpWithCsrfAndGetsANewThumbnailUrl() throws Exception {
        JsonObject photo = object(admin.get(PHOTOS + "/" + photoId).body());
        String oldThumb = photo.getString("thumbUrl");
        assertThat(oldThumb).isEqualTo(PHOTOS + "/" + photoId + "/thumb.jpg?v=" + photo.getInt("version"));
        JsonObject rotate = Json.createObjectBuilder().add("version", photo.getInt("version")).add("degrees", 90)
                .build();
        // mutating: session and CSRF header like every admin call
        assertThat(server.client().post(PHOTOS + "/" + photoId + "/rotate", rotate).statusCode()).isEqualTo(401);
        assertThat(admin.postWithoutCsrf(PHOTOS + "/" + photoId + "/rotate", rotate).statusCode()).isEqualTo(403);

        HttpResponse<String> turned = admin.post(PHOTOS + "/" + photoId + "/rotate", rotate);
        assertThat(turned.statusCode()).as(turned.body()).isEqualTo(200);
        JsonObject after = ApiClient.json(turned);
        assertThat(after.getInt("width")).isEqualTo(400);
        assertThat(after.getInt("height")).isEqualTo(200);
        assertThat(after.getString("thumbUrl")).isNotEqualTo(oldThumb);
        HttpResponse<byte[]> thumb = admin.getBytes(after.getString("thumbUrl"));
        assertThat(thumb.statusCode()).isEqualTo(200);
        BufferedImage picture = ImageIO.read(new ByteArrayInputStream(thumb.body()));
        assertThat(picture.getWidth()).isEqualTo(400);
        assertThat(picture.getHeight()).isEqualTo(200);

        // the same request again is stale: 409 with the current photo
        HttpResponse<String> stale = admin.post(PHOTOS + "/" + photoId + "/rotate", rotate);
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(ApiClient.json(stale).getJsonObject("current").getInt("version")).isEqualTo(after.getInt("version"));
        HttpResponse<String> invalid = admin.post(PHOTOS + "/" + photoId + "/rotate", Json.createObjectBuilder()
                .add("version", after.getInt("version")).add("degrees", 45).build());
        assertThat(invalid.statusCode()).isEqualTo(400);

        HttpResponse<String> back = admin.post(PHOTOS + "/" + photoId + "/rotate", Json.createObjectBuilder()
                .add("version", after.getInt("version")).add("degrees", 270).build());
        assertThat(back.statusCode()).as(back.body()).isEqualTo(200);
        assertThat(ApiClient.json(back).getInt("width")).isEqualTo(200);
    }

    @Test
    @Order(20)
    void thePreviewAndDeleteWork() throws Exception {
        HttpResponse<byte[]> preview = admin.getBytes(PHOTOS + "/" + photoId + "/preview.png?w=6&h=4&targetId="
                + targetId);
        assertThat(preview.statusCode()).isEqualTo(200);
        assertThat(preview.headers().firstValue("Content-Type")).contains("image/png");
        assertThat(PngInfo.of(preview.body()).grays()).hasSizeLessThanOrEqualTo(16);

        assertThat(admin.delete(PHOTOS + "/" + photoId).statusCode()).isEqualTo(204);
        assertThat(admin.getBytes(PHOTOS + "/" + photoId + "/thumb.jpg").statusCode()).isEqualTo(404);
        assertThat(array(admin.get(PHOTOS).body())).isEmpty();
        HttpResponse<byte[]> empty = admin.getBytes("/api/targets/" + targetId + "/image.png?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8));
        assertThat(empty.statusCode()).isEqualTo(200);
    }
}
