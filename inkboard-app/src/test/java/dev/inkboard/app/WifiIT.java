package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.NotFoundException;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * Wi-Fi QR widget end to end against the packaged WAR: a network is created over HTTP (session, CSRF), its password
 * is never returned; a page with {@code wifi.qr} is saved; the Kindle PNG (token) decodes to the Wi-Fi payload,
 * also after the target is turned by 90°; a deleted network leaves a notice instead of a code.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class WifiIT {

    private static final String SSID = "Café;Gäste,1:\"x\"\\";
    private static final String PASSWORD = "Sonnen;schein:2026";
    private static final String PAYLOAD = "WIFI:T:WPA;S:Café\\;Gäste\\,1\\:\\\"x\\\"\\\\;P:Sonnen\\;schein\\:2026;;";

    private static EmbeddedInkboard server;
    private static ApiClient admin;
    private static String networkId;
    private static String targetId;
    private static String token;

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

    private static String decode(byte[] png) throws Exception {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(image.getWidth()).isEqualTo(1072);
        assertThat(image.getHeight()).isEqualTo(1448);
        try {
            return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(
                    new BufferedImageLuminanceSource(image))), Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE,
                    DecodeHintType.POSSIBLE_FORMATS, List.of(BarcodeFormat.QR_CODE))).getText();
        } catch (NotFoundException e) {
            return null;
        }
    }

    private static byte[] kindleImage() throws Exception {
        HttpResponse<byte[]> image = admin.getBytes("/api/targets/" + targetId + "/image.png?token=" + token);
        assertThat(image.statusCode()).isEqualTo(200);
        assertThat(image.headers().firstValue("Content-Type")).contains("image/png");
        return image.body();
    }

    @Test
    @Order(1)
    void aNetworkIsCreatedAndItsPasswordIsNeverReturned() throws Exception {
        HttpResponse<String> created = admin.post("/api/admin/wifi/networks", Json.createObjectBuilder()
                .add("name", "Gäste-WLAN").add("ssid", SSID).add("security", "WPA").add("password", PASSWORD)
                .build());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        assertThat(created.body()).doesNotContain("Sonnen");
        JsonObject network = ApiClient.json(created);
        networkId = network.getString("id");
        assertThat(network.getBoolean("hasPassword")).isTrue();
        assertThat(network.getString("ssid")).isEqualTo(SSID);

        HttpResponse<String> list = admin.get("/api/admin/wifi/networks");
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).doesNotContain("Sonnen");
        assertThat(Json.createReader(new StringReader(list.body())).readArray()).hasSize(1);

        // CSRF and validation conventions of the admin API
        assertThat(admin.postWithoutCsrf("/api/admin/wifi/networks", Json.createObjectBuilder().add("name", "x")
                .add("ssid", "y").add("security", "nopass").build()).statusCode()).isEqualTo(403);
        HttpResponse<String> invalid = admin.post("/api/admin/wifi/networks", Json.createObjectBuilder()
                .add("name", "x").add("ssid", "y").add("password", "kurz").build());
        assertThat(invalid.statusCode()).isEqualTo(400);
        assertThat(ApiClient.json(invalid).getString("code")).isEqualTo("validation_failed");
        assertThat(invalid.body()).doesNotContain("kurz\"");

        // a stale version is a 409 with the current network
        int version = network.getInt("version");
        assertThat(admin.put("/api/admin/wifi/networks/" + networkId, Json.createObjectBuilder()
                .add("version", version).add("name", "Gäste").build()).statusCode()).isEqualTo(200);
        HttpResponse<String> stale = admin.put("/api/admin/wifi/networks/" + networkId, Json.createObjectBuilder()
                .add("version", version).add("name", "Alt").build());
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(ApiClient.json(stale).getJsonObject("current").getString("name")).isEqualTo("Gäste");
        assertThat(admin.get("/api/admin/wifi/networks/999999").statusCode()).isEqualTo(404);
    }

    @Test
    @Order(2)
    void theWidgetIsInThePaletteAndOnAPage() throws Exception {
        JsonArray types = Json.createReader(new StringReader(admin.get("/api/admin/widget-types").body())).readArray();
        JsonObject qr = types.stream().map(type -> type.asJsonObject())
                .filter(type -> type.getString("id").equals("wifi.qr")).findFirst().orElseThrow();
        assertThat(qr.getString("module")).isEqualTo("wifi");
        assertThat(qr.toString()).contains("\"value\":\"" + networkId + "\"").doesNotContain("Sonnen");

        JsonObject target = ApiClient.json(admin.post("/api/admin/targets", Json.createObjectBuilder()
                .add("name", "Flur").build()));
        targetId = target.getString("id");
        token = target.getString("accessToken");
        HttpResponse<String> page = admin.post("/api/admin/targets/" + targetId + "/pages", Json.createObjectBuilder()
                .add("name", "Gäste")
                .add("widgets", Json.createArrayBuilder().add(Json.createObjectBuilder()
                        .add("type", "wifi.qr").add("x", 0).add("y", 0).add("w", 6).add("h", 5)
                        .add("config", Json.createObjectBuilder().add("network", networkId)
                                .add("showPassword", true))))
                .build());
        assertThat(page.statusCode()).as(page.body()).isEqualTo(201);
        assertThat(page.body()).doesNotContain("Sonnen");

        // an unknown network id is refused when the layout is saved
        HttpResponse<String> unknown = admin.post("/api/admin/targets/" + targetId + "/pages",
                Json.createObjectBuilder().add("name", "Falsch").add("widgets", Json.createArrayBuilder()
                        .add(Json.createObjectBuilder().add("type", "wifi.qr").add("x", 0).add("y", 0).add("w", 6)
                                .add("h", 5).add("config", Json.createObjectBuilder().add("network", "424242"))))
                        .build());
        assertThat(unknown.statusCode()).isEqualTo(400);
    }

    @Test
    @Order(3)
    void theKindleImageDecodesToTheWifiPayloadAlsoTurned() throws Exception {
        assertThat(decode(kindleImage())).isEqualTo(PAYLOAD);

        HttpResponse<String> turned = admin.put("/api/admin/targets/" + targetId, Json.createObjectBuilder()
                .add("rotation", 90).build());
        assertThat(turned.statusCode()).as(turned.body()).isEqualTo(200);
        assertThat(decode(kindleImage())).isEqualTo(PAYLOAD);

        HttpResponse<byte[]> preview = admin.getBytes("/api/admin/wifi/networks/" + networkId + "/preview.png?lang=en");
        assertThat(preview.statusCode()).isEqualTo(200);
        assertThat(preview.headers().firstValue("Cache-Control")).contains("no-store");
    }

    @Test
    @Order(4)
    void aDeletedNetworkLeavesANoticeNotACrash() throws Exception {
        assertThat(admin.delete("/api/admin/wifi/networks/" + networkId).statusCode()).isEqualTo(204);
        assertThat(decode(kindleImage())).isNull();
        assertThat(admin.delete("/api/admin/wifi/networks/" + networkId).statusCode()).isEqualTo(404);
    }
}
