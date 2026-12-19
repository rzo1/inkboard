package dev.inkboard.wifi.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.web.ApiError;
import dev.inkboard.wifi.qr.WifiSecurity;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;
import org.junit.jupiter.api.Test;

class WifiInputTest {

    private static final WifiNetwork BASE = new WifiNetwork(7, "Gäste-WLAN", "Gast", WifiSecurity.WPA, true, true, 3,
            1, 2);

    private static JsonObject json(String text) {
        return Json.createReader(new StringReader(text)).readObject();
    }

    private static ApiError invalid(WifiNetwork base, String body) {
        try {
            WifiInput.merge(base, json(body));
        } catch (ApiError e) {
            return e;
        }
        throw new AssertionError("expected a validation error for " + body);
    }

    @Test
    void createNeedsNameAndSsidAndDefaultsToWpa() {
        WifiInput input = WifiInput.merge(null, json("{\"name\":\"  Gäste-WLAN \",\"ssid\":\" Gast \","
                + "\"password\":\"Sonnenschein-2026\"}"));
        assertThat(input.name()).isEqualTo("Gäste-WLAN");
        assertThat(input.ssid()).as("an SSID is kept exactly, spaces are part of it").isEqualTo(" Gast ");
        assertThat(input.security()).isEqualTo(WifiSecurity.WPA);
        assertThat(input.passwordChange()).isEqualTo(PasswordChange.SET);
        assertThat(input.hidden()).isFalse();

        ApiError error = invalid(null, "{}");
        assertThat(error.status()).isEqualTo(400);
        assertThat(error.details()).containsExactly("name: required", "ssid: required");
    }

    @Test
    void anAbsentPasswordIsKeptNullOrEmptyClearsIt() {
        assertThat(WifiInput.merge(BASE, json("{\"name\":\"Neu\"}")).passwordChange()).isEqualTo(PasswordChange.KEEP);
        assertThat(WifiInput.merge(BASE, json("{\"password\":null}")).passwordChange())
                .isEqualTo(PasswordChange.CLEAR);
        assertThat(WifiInput.merge(BASE, json("{\"password\":\"\"}")).passwordChange())
                .isEqualTo(PasswordChange.CLEAR);
        WifiInput kept = WifiInput.merge(BASE, json("{\"version\":3}"));
        assertThat(kept.name()).isEqualTo("Gäste-WLAN");
        assertThat(kept.ssid()).isEqualTo("Gast");
        assertThat(kept.hidden()).isTrue();
        assertThat(kept.security()).isEqualTo(WifiSecurity.WPA);
    }

    @Test
    void theSsidHasAtMost32BytesInUtf8() {
        assertThat(WifiInput.merge(null, json("{\"name\":\"n\",\"ssid\":\"" + "a".repeat(32) + "\"}")).ssid())
                .hasSize(32);
        assertThat(invalid(null, "{\"name\":\"n\",\"ssid\":\"" + "a".repeat(33) + "\"}").details())
                .anyMatch(d -> d.startsWith("ssid: must have at most 32 bytes"));
        // 16 umlauts are 32 bytes, 17 are 34
        assertThat(WifiInput.merge(null, json("{\"name\":\"n\",\"ssid\":\"" + "ä".repeat(16) + "\"}")).ssid())
                .hasSize(16);
        assertThat(invalid(null, "{\"name\":\"n\",\"ssid\":\"" + "ä".repeat(17) + "\"}").details())
                .anyMatch(d -> d.startsWith("ssid: must have at most 32 bytes"));
        assertThat(invalid(null, "{\"name\":\"n\",\"ssid\":\"   \"}").details()).contains("ssid: required");
        assertThat(invalid(null, "{\"name\":\"n\",\"ssid\":\"a\\nb\"}").details())
                .anyMatch(d -> d.startsWith("ssid: must not contain"));
        assertThat(invalid(null, "{\"name\":\"n\",\"ssid\":\"\\ud800x\"}").details())
                .contains("ssid: contains invalid characters");
    }

    @Test
    void typesLengthsAndShapesAreChecked() {
        assertThat(invalid(BASE, "{\"security\":\"WPA3\"}").details()).contains("security: must be WPA, WEP or nopass");
        assertThat(invalid(BASE, "{\"hidden\":\"yes\"}").details()).contains("hidden: must be true or false");
        assertThat(invalid(BASE, "{\"name\":42}").details()).anyMatch(d -> d.startsWith("name: must be a string"));
        assertThat(invalid(BASE, "{\"name\":\"" + "n".repeat(101) + "\"}").details())
                .contains("name: must have at most 100 characters");
        assertThat(invalid(BASE, "{\"password\":\"" + "p".repeat(65) + "\"}").details())
                .contains("password: must have at most 64 characters");
        assertThat(WifiInput.merge(BASE, json("{\"security\":\"nopass\"}")).security()).isEqualTo(WifiSecurity.NOPASS);
    }

    @Test
    void neverShowsThePassword() {
        WifiInput input = WifiInput.merge(BASE, json("{\"password\":\"streng-geheim-42\"}"));
        assertThat(input.toString()).doesNotContain("streng-geheim-42");
        ApiError error = invalid(BASE, "{\"password\":\"" + "geheim".repeat(11) + "\"}");
        assertThat(error.body().toString()).doesNotContain("geheim");
    }

    @Test
    void anInvalidTypeIsReportedWithoutTheValue() {
        assertThatThrownBy(() -> WifiInput.merge(BASE, json("{\"password\":12345678}")))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.details())
                        .containsExactly("password: must be a string"));
    }
}
