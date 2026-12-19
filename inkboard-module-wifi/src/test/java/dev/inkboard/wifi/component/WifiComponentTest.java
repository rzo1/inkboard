package dev.inkboard.wifi.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.wifi.qr.WifiCredentials;
import dev.inkboard.wifi.qr.WifiSecurity;
import dev.inkboard.wifi.store.CredentialsLookup;
import dev.inkboard.wifi.store.WifiNetworkService;
import dev.inkboard.wifi.testsupport.QrDecoder;
import dev.inkboard.wifi.web.WifiResource;
import dev.inkboard.wifi.widget.WifiQrWidget;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.ws.rs.core.Response;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The Wi-Fi module inside the real core: module and widget discovery, the Flyway migration, CRUD over the REST
 * resource with validation, write-only password and optimistic versioning (JPA, JTA), the password encrypted at
 * rest with the core's AES-GCM cipher, and the widget on a page of the Kindle endpoint (decoded with ZXing), also
 * after the target is turned by 90° and after its network is deleted.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class WifiComponentTest extends WifiComponentTestBase {

    private static final String PASSWORD = "Sonnenschein-2026";

    @Inject
    private ModuleRegistry registry;

    @Inject
    private Jdbc jdbc;

    @Inject
    private WifiResource resource;

    @Inject
    private WifiNetworkService service;

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private SecretCipher cipher;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM wifi_network");
    }

    private static byte[] body(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    private static JsonObject json(Response response) {
        return Json.createReader(new StringReader((String) response.getEntity())).readObject();
    }

    private static ApiError apiError(Supplier<Response> call) {
        try {
            Response response = call.get();
            throw new AssertionError("expected an API error, got " + response.getStatus() + " " + response.getEntity());
        } catch (ApiError e) {
            return e;
        }
    }

    private JsonObject create(String json) {
        Response response = resource.create(body(json));
        assertThat(response.getStatus()).isEqualTo(201);
        return json(response);
    }

    private JsonObject guest() {
        return create("{\"name\":\"Gäste-WLAN\",\"ssid\":\"Inkboard-Gast\",\"security\":\"WPA\",\"password\":\""
                + PASSWORD + "\"}");
    }

    // ---- wiring ------------------------------------------------------------------------------------

    @Test
    void theModuleAndItsWidgetAreDiscoveredAndMigrated() {
        assertThat(registry.module("wifi")).isPresent();
        assertThat(registry.widgetType(WifiQrWidget.ID)).isPresent();
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM wifi_lock", rs -> rs.getInt(1))).contains(1);
    }

    // ---- REST and encryption at rest ---------------------------------------------------------------

    @Test
    void thePasswordIsEncryptedAtRestAndNeverReturned() {
        JsonObject created = guest();
        assertThat(created.getString("name")).isEqualTo("Gäste-WLAN");
        assertThat(created.getString("ssid")).isEqualTo("Inkboard-Gast");
        assertThat(created.getString("security")).isEqualTo("WPA");
        assertThat(created.getBoolean("hasPassword")).isTrue();
        assertThat(created.getBoolean("hidden")).isFalse();
        assertThat(created.getInt("version")).isNotNegative();
        assertThat(created.containsKey("password")).isFalse();
        assertThat(created.toString()).doesNotContain(PASSWORD);

        long id = Long.parseLong(created.getString("id"));
        String stored = jdbc.queryOne("SELECT password_enc FROM wifi_network WHERE id = ?", rs -> rs.getString(1), id)
                .orElseThrow();
        assertThat(stored).isNotBlank().doesNotContain(PASSWORD).doesNotContain("Sonnenschein");
        // the whole row as text: the plaintext is nowhere
        String row = jdbc.queryOne("SELECT CAST(w.* AS TEXT) FROM wifi_network w WHERE id = ?", rs -> rs.getString(1),
                id).orElseThrow();
        assertThat(row).contains("Inkboard-Gast").doesNotContain(PASSWORD);
        assertThat(cipher.decrypt(stored)).isEqualTo(PASSWORD);

        for (Response response : List.of(resource.list(), resource.get(created.getString("id")))) {
            assertThat((String) response.getEntity()).doesNotContain(PASSWORD).contains("\"hasPassword\":true");
            assertThat(response.getHeaderString("Cache-Control")).isEqualTo("no-store");
        }
        assertThat(service.credentials(id)).isEqualTo(new CredentialsLookup.Found("Gäste-WLAN",
                new WifiCredentials("Inkboard-Gast", WifiSecurity.WPA, PASSWORD, false)));
    }

    @Test
    void anAbsentPasswordIsKeptANewOneReplacesItAndTheVersionIsChecked() {
        JsonObject created = guest();
        String id = created.getString("id");
        int v = created.getInt("version");
        String encrypted = jdbc.queryOne("SELECT password_enc FROM wifi_network", rs -> rs.getString(1)).orElseThrow();

        Response renamed = resource.update(id, body("{\"version\":" + v + ",\"name\":\"Gäste\",\"hidden\":true}"));
        assertThat(renamed.getStatus()).isEqualTo(200);
        JsonObject updated = json(renamed);
        assertThat(updated.getString("name")).isEqualTo("Gäste");
        assertThat(updated.getBoolean("hidden")).isTrue();
        assertThat(updated.getBoolean("hasPassword")).isTrue();
        assertThat(updated.getInt("version")).isEqualTo(v + 1);
        assertThat(jdbc.queryOne("SELECT password_enc FROM wifi_network", rs -> rs.getString(1))).contains(encrypted);

        // a stale version: 409 with the current network, nothing written
        ApiError stale = apiError(() -> resource.update(id, body("{\"version\":" + v + ",\"name\":\"Alt\"}")));
        assertThat(stale.status()).isEqualTo(409);
        assertThat(stale.code()).isEqualTo("conflict");
        assertThat(stale.current().asJsonObject().getString("name")).isEqualTo("Gäste");
        assertThat(stale.current().toString()).doesNotContain(PASSWORD);

        assertThat(json(resource.update(id, body("{\"version\":" + (v + 1)
                + ",\"password\":\"neues-passwort-1\"}"))).getInt("version")).isEqualTo(v + 2);
        assertThat(service.credentials(Long.parseLong(id))).isInstanceOfSatisfying(CredentialsLookup.Found.class,
                found -> assertThat(found.credentials().password()).isEqualTo("neues-passwort-1"));

        // version is required, missing networks are 404
        assertThat(apiError(() -> resource.update(id, body("{\"name\":\"x\"}"))).status()).isEqualTo(400);
        assertThat(apiError(() -> resource.update("999999", body("{\"version\":0}"))).status()).isEqualTo(404);
        assertThat(apiError(() -> resource.get("abc")).status()).isEqualTo(404);
        assertThat(apiError(() -> resource.delete("999999")).status()).isEqualTo(404);
    }

    @Test
    void thePasswordMustSuitTheTypeAndErrorsNeverQuoteIt() {
        ApiError tooShort = apiError(() -> resource.create(body("{\"name\":\"n\",\"ssid\":\"s\",\"password\":"
                + "\"kurz-1\"}")));
        assertThat(tooShort.status()).isEqualTo(400);
        assertThat(tooShort.body().toString()).contains("password").doesNotContain("kurz-1");
        ApiError umlaut = apiError(() -> resource.create(body("{\"name\":\"n\",\"ssid\":\"s\",\"password\":"
                + "\"Größenwahn-123\"}")));
        assertThat(umlaut.body().toString()).doesNotContain("Größenwahn");
        assertThat(apiError(() -> resource.create(body("{\"name\":\"n\",\"ssid\":\"s\"}"))).details())
                .containsExactly("password: required for WPA");
        assertThat(apiError(() -> resource.create(body("{\"name\":\"n\",\"ssid\":\"s\",\"security\":\"nopass\","
                + "\"password\":\"egal-egal\"}"))).details())
                .containsExactly("password: an open network (nopass) has no password");
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM wifi_network", rs -> rs.getInt(1))).contains(0);

        // WPA -> open clears the stored password; open -> WPA needs a new one
        JsonObject created = guest();
        String id = created.getString("id");
        int v = created.getInt("version");
        JsonObject open = json(resource.update(id, body("{\"version\":" + v + ",\"security\":\"nopass\"}")));
        assertThat(open.getBoolean("hasPassword")).isFalse();
        assertThat(jdbc.queryOne("SELECT password_enc FROM wifi_network", rs -> rs.getString(1)).orElse(null))
                .isNull();
        assertThat(apiError(() -> resource.update(id, body("{\"version\":" + (v + 1) + ",\"security\":\"WPA\"}")))
                .details()).containsExactly("password: required for WPA");
        // WPA -> WEP keeps a stored password only if it is a valid WEP key
        resource.update(id, body("{\"version\":" + (v + 1) + ",\"security\":\"WPA\",\"password\":\"" + PASSWORD
                + "\"}"));
        ApiError wep = apiError(() -> resource.update(id, body("{\"version\":" + (v + 2) + ",\"security\":\"WEP\"}")));
        assertThat(wep.details()).containsExactly("password: the stored password does not suit WEP; please enter it "
                + "again");
        assertThat(wep.body().toString()).doesNotContain(PASSWORD);
        assertThat(json(resource.update(id, body("{\"version\":" + (v + 2)
                + ",\"security\":\"WEP\",\"password\":\"abcde\"}")))
                .getString("security")).isEqualTo("WEP");
    }

    @Test
    void anUnreadableStoredPasswordIsReportedNotThrown() {
        JsonObject created = guest();
        long id = Long.parseLong(created.getString("id"));
        jdbc.update("UPDATE wifi_network SET password_enc = ? WHERE id = ?", cipher.encrypt("x").substring(0, 10),
                id);
        assertThat(service.credentials(id)).isInstanceOf(CredentialsLookup.Unreadable.class);
        assertThat(service.credentials(424242)).isInstanceOf(CredentialsLookup.Missing.class);
        ApiError error = apiError(() -> resource.update(Long.toString(id), body("{\"version\":"
                + created.getInt("version") + ",\"name\":\"x\"}")));
        assertThat(error.details()).containsExactly("password: the stored password cannot be read; please enter it "
                + "again");
    }

    @Test
    void theListIsSortedByNameAndTheLimitHolds() {
        create("{\"name\":\"Zuhause\",\"ssid\":\"z\",\"security\":\"nopass\"}");
        create("{\"name\":\"Arbeit\",\"ssid\":\"a\",\"security\":\"nopass\"}");
        JsonArray list = Json.createReader(new StringReader((String) resource.list().getEntity())).readArray();
        assertThat(list.stream().map(v -> v.asJsonObject().getString("name")).toList())
                .containsExactly("Arbeit", "Zuhause");
        for (int i = 2; i < WifiNetworkService.MAX_NETWORKS; i++) {
            create("{\"name\":\"N" + i + "\",\"ssid\":\"s\",\"security\":\"nopass\"}");
        }
        ApiError limit = apiError(() -> resource.create(body("{\"name\":\"zu viel\",\"ssid\":\"s\","
                + "\"security\":\"nopass\"}")));
        assertThat(limit.status()).isEqualTo(409);
        assertThat(limit.code()).isEqualTo("limit_reached");
    }

    // ---- the widget on the Kindle endpoint ---------------------------------------------------------

    @Test
    void theKindleImageDecodesToThePayloadAlsoTurnedAndShowsANoticeAfterTheNetworkIsDeleted() {
        JsonObject network = create("{\"name\":\"Café\",\"ssid\":\"Café;Gäste,1:\\\"x\\\"\\\\\",\"password\":"
                + "\"p;a,s:s\\\"w\\\\ord 1\",\"hidden\":true}");
        String expected = new WifiCredentials("Café;Gäste,1:\"x\"\\", WifiSecurity.WPA, "p;a,s:s\"w\\ord 1", true)
                .payload();
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(token)).getId();
        String config = "{\"network\":\"" + network.getString("id") + "\",\"showPassword\":true}";
        targets.createPage(targetId, "WLAN", List.of(new WidgetData(null, WifiQrWidget.ID, 0, 0, 6, 4, config)));
        // the page and layout JSON hold only the network id
        assertThat(targets.pages(targetId).toString() + targets.widgets(targets.pages(targetId).get(0).getId()))
                .doesNotContain("ord 1");

        byte[] portrait = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png();
        assertThat(QrDecoder.image(portrait).getWidth()).isEqualTo(1072);
        QrDecoder.Decoded decoded = QrDecoder.decode(portrait);
        assertThat(decoded.text()).isEqualTo(expected);
        assertThat(decoded.wifi().getSsid()).isEqualTo("Café;Gäste,1:\"x\"\\");
        assertThat(decoded.wifi().isHidden()).isTrue();

        targets.updateTarget(targetId, t -> new TargetData(t.name(), t.width(), t.height(), 90, t.grayLevels(),
                t.locale(), t.timezone(), t.latitude(), t.longitude(), t.refreshSeconds(), t.footerEnabled(),
                t.footerCorner(), t.footerBattery(), t.quietHours()));
        byte[] turned = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png();
        assertThat(QrDecoder.image(turned).getWidth()).isEqualTo(1072);
        assertThat(turned).isNotEqualTo(portrait);
        assertThat(QrDecoder.decode(turned).text()).isEqualTo(expected);

        assertThat(resource.delete(network.getString("id")).getStatus()).isEqualTo(204);
        byte[] deleted = kindle.fetch(targetId, token, Telemetry.NONE, null).orElseThrow().png();
        assertThat(QrDecoder.tryDecode(QrDecoder.image(deleted))).isEmpty();
        assertThat(deleted).isNotEqualTo(turned);
    }

    @Test
    void thePreviewRendersTheStoredNetwork() {
        JsonObject network = guest();
        Response preview = resource.preview(network.getString("id"), null, "en", 6, 6);
        assertThat(preview.getStatus()).isEqualTo(200);
        assertThat(preview.getMediaType().toString()).isEqualTo("image/png");
        assertThat(preview.getHeaderString("Cache-Control")).isEqualTo("no-store");
        assertThat(QrDecoder.decode((byte[]) preview.getEntity()).text())
                .isEqualTo("WIFI:T:WPA;S:Inkboard-Gast;P:" + PASSWORD + ";;");
        assertThat(apiError(() -> resource.preview(network.getString("id"), null, "fr", null, null)).status())
                .isEqualTo(400);
        assertThat(apiError(() -> resource.preview(network.getString("id"), "no-such-target", null, null, null))
                .status()).isEqualTo(404);
        assertThat(apiError(() -> resource.preview("999999", null, null, null, null)).status()).isEqualTo(404);
    }

    @Test
    void theWidgetsNetworkChoiceComesFromTheDatabase() {
        JsonObject network = guest();
        String schema = registry.widgetType(WifiQrWidget.ID).orElseThrow().configSchema().toJson().toString();
        assertThat(schema).contains("\"value\":\"" + network.getString("id") + "\"", "Gäste-WLAN (Inkboard-Gast)")
                .doesNotContain(PASSWORD);
        assertThatThrownBy(() -> resource.create(body("not json"))).isInstanceOf(ApiError.class);
    }

    // ---- adversary round 1: WPA3-only and quote warnings -------------------------------------------

    @Test
    void aWpa3OnlyNetworkIsStoredAsSaeAndQuotedValuesAreWarnedAbout() {
        JsonObject created = create("{\"name\":\"Neu\",\"ssid\":\"\\\"Gast\\\"\",\"security\":\"SAE\","
                + "\"password\":\"\\\"wpa3-only\\\"\"}");
        assertThat(created.getString("security")).isEqualTo("SAE");
        assertThat(created.getJsonArray("warnings").getValuesAs(jakarta.json.JsonString.class).stream()
                .map(jakarta.json.JsonString::getString).toList())
                .hasSize(2).allSatisfy(warning -> assertThat(warning).doesNotContain("wpa3-only"));
        long id = Long.parseLong(created.getString("id"));
        assertThat(jdbc.queryOne("SELECT security FROM wifi_network WHERE id = ?", rs -> rs.getString(1), id))
                .contains("SAE");
        // later reads know only the SSID's warning (the password is write-only)
        assertThat(json(resource.get(created.getString("id"))).getJsonArray("warnings")).hasSize(1);
        assertThat(service.credentials(id)).isEqualTo(new CredentialsLookup.Found("Neu",
                new WifiCredentials("\"Gast\"", WifiSecurity.SAE, "\"wpa3-only\"", false)));
        // a 64-digit hex key is WPA only
        ApiError error = apiError(() -> resource.update(created.getString("id"), body("{\"version\":"
                + created.getInt("version") + ",\"password\":\"" + "0123456789abcdef".repeat(4) + "\"}")));
        assertThat(error.status()).isEqualTo(400);
        assertThat(guest().getJsonArray("warnings")).isEmpty();
    }
}
