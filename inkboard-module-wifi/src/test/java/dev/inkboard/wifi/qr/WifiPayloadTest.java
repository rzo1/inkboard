package dev.inkboard.wifi.qr;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class WifiPayloadTest {

    @Test
    void wpaNetworkWithAllFieldsInTheFixedOrder() {
        assertThat(new WifiCredentials("Inkboard-Gast", WifiSecurity.WPA, "Sonnenschein-2026", false).payload())
                .isEqualTo("WIFI:T:WPA;S:Inkboard-Gast;P:Sonnenschein-2026;;");
    }

    @Test
    void theFiveSpecialCharactersAreEscapedInSsidAndPassword() {
        WifiCredentials credentials = new WifiCredentials("Café;Gäste,1:\"x\"\\", WifiSecurity.WPA,
                "a;b,c:d\"e\\f", false);
        assertThat(credentials.payload())
                .isEqualTo("WIFI:T:WPA;S:Café\\;Gäste\\,1\\:\\\"x\\\"\\\\;P:a\\;b\\,c\\:d\\\"e\\\\f;;");
        assertThat(WifiPayload.escape("plain text-_.!?#")).isEqualTo("plain text-_.!?#");
    }

    @Test
    void hiddenOnlyForHiddenNetworks() {
        assertThat(new WifiCredentials("Versteckt", WifiSecurity.WPA, "geheim-123", true).payload())
                .isEqualTo("WIFI:T:WPA;S:Versteckt;P:geheim-123;H:true;;");
        assertThat(new WifiCredentials("Sichtbar", WifiSecurity.WPA, "geheim-123", false).payload())
                .doesNotContain("H:");
    }

    @Test
    void openNetworksHaveNoPasswordField() {
        assertThat(new WifiCredentials("Offen", WifiSecurity.NOPASS, null, false).payload())
                .isEqualTo("WIFI:T:nopass;S:Offen;;");
        assertThat(new WifiCredentials("Offen", WifiSecurity.NOPASS, null, true).payload())
                .isEqualTo("WIFI:T:nopass;S:Offen;H:true;;");
        assertThat(new WifiCredentials("Alt", WifiSecurity.WEP, "abcde", false).payload())
                .isEqualTo("WIFI:T:WEP;S:Alt;P:abcde;;");
    }

    @Test
    void credentialsNeverShowThePasswordAndMatchTheirType() {
        WifiCredentials credentials = new WifiCredentials("Netz", WifiSecurity.WPA, "streng-geheim-42", false);
        assertThat(credentials.toString()).doesNotContain("streng-geheim-42").contains("***");
        assertThatThrownBy(() -> new WifiCredentials("Netz", WifiSecurity.WPA, null, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WifiCredentials("Netz", WifiSecurity.NOPASS, "x", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theMatrixIsLevelMWithoutBoostAndDeterministic() {
        String payload = new WifiCredentials("Inkboard-Gast", WifiSecurity.WPA, "Sonnenschein-2026", false).payload();
        WifiQr first = WifiQr.encode(payload);
        WifiQr second = WifiQr.encode(payload);
        assertThat(first.size()).isEqualTo(second.size());
        for (int y = 0; y < first.size(); y++) {
            for (int x = 0; x < first.size(); x++) {
                assertThat(first.dark(x, y)).isEqualTo(second.dark(x, y));
            }
        }
        // 48 bytes in byte mode at level M: version 4 (33 modules; version 3 holds 42 bytes)
        assertThat(payload).hasSize(48);
        assertThat(first.size()).isEqualTo(33);
        assertThat(first.sizeWithQuietZone()).isEqualTo(33 + 8);
        // the finder pattern's corner
        assertThat(first.dark(0, 0)).isTrue();
        assertThat(first.dark(-1, 0)).isFalse();
        assertThat(first.dark(first.size(), 0)).isFalse();
    }
}
