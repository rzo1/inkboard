package dev.inkboard.wifi.qr;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class WifiSecurityTest {

    @Test
    void parsesTheThreeTypesCaseInsensitively() {
        assertThat(WifiSecurity.parse("WPA")).contains(WifiSecurity.WPA);
        assertThat(WifiSecurity.parse(" wpa ")).contains(WifiSecurity.WPA);
        assertThat(WifiSecurity.parse("WEP")).contains(WifiSecurity.WEP);
        assertThat(WifiSecurity.parse("nopass")).contains(WifiSecurity.NOPASS);
        assertThat(WifiSecurity.parse("NOPASS")).contains(WifiSecurity.NOPASS);
        assertThat(WifiSecurity.parse("sae")).contains(WifiSecurity.SAE);
        assertThat(WifiSecurity.parse("WPA2")).isEmpty();
        assertThat(WifiSecurity.parse(null)).isEmpty();
    }

    @Test
    void wpaPassphrasesHave8To63PrintableAsciiCharactersOr64HexDigits() {
        assertThat(WifiSecurity.WPA.passwordProblem("12345678")).isEmpty();
        assertThat(WifiSecurity.WPA.passwordProblem("x".repeat(63))).isEmpty();
        assertThat(WifiSecurity.WPA.passwordProblem("with spaces and ;,:\"\\ ok")).isEmpty();
        assertThat(WifiSecurity.WPA.passwordProblem("0123456789abcdefABCDEF0123456789abcdef0123456789abcdef0123456789"))
                .isEmpty();
        assertThat(WifiSecurity.WPA.passwordProblem("1234567")).isPresent();
        assertThat(WifiSecurity.WPA.passwordProblem("g".repeat(64))).isPresent();
        assertThat(WifiSecurity.WPA.passwordProblem("x".repeat(65))).isPresent();
        assertThat(WifiSecurity.WPA.passwordProblem("Größe-1234")).isPresent();
        assertThat(WifiSecurity.WPA.passwordProblem("tab\there1")).isPresent();
        assertThat(WifiSecurity.WPA.passwordProblem(null)).contains("required for WPA");
        assertThat(WifiSecurity.WPA.passwordProblem("")).isPresent();
    }

    @Test
    void wepKeysHave5Or13CharactersOr10Or26HexDigits() {
        assertThat(WifiSecurity.WEP.passwordProblem("abcde")).isEmpty();
        assertThat(WifiSecurity.WEP.passwordProblem("abcdefghijklm")).isEmpty();
        assertThat(WifiSecurity.WEP.passwordProblem("0123456789")).isEmpty();
        assertThat(WifiSecurity.WEP.passwordProblem("0123456789abcdef0123456789")).isEmpty();
        assertThat(WifiSecurity.WEP.passwordProblem("abcdef")).isPresent();
        assertThat(WifiSecurity.WEP.passwordProblem("012345678z")).isPresent();
    }

    @Test
    void openNetworksHaveNoPasswordAndProblemsNeverQuoteThePassword() {
        assertThat(WifiSecurity.NOPASS.passwordProblem(null)).isEmpty();
        assertThat(WifiSecurity.NOPASS.passwordProblem("irgendwas")).isPresent();
        String secret = "Geheim-Ölpreis";
        assertThat(WifiSecurity.WPA.passwordProblem(secret))
                .hasValueSatisfying(p -> assertThat(p).doesNotContain(secret));
        assertThat(WifiSecurity.WEP.passwordProblem(secret))
                .hasValueSatisfying(p -> assertThat(p).doesNotContain(secret));
        assertThat(WifiSecurity.NOPASS.passwordProblem(secret))
                .hasValueSatisfying(p -> assertThat(p).doesNotContain(secret));
    }

    @Test
    void wpa3OnlySaePasswordsHave8To63PrintableAsciiCharactersAndNoHexKey() {
        assertThat(WifiSecurity.SAE.wireName()).isEqualTo("SAE");
        assertThat(WifiSecurity.SAE.hasPassword()).isTrue();
        assertThat(WifiSecurity.SAE.passwordProblem("12345678")).isEmpty();
        assertThat(WifiSecurity.SAE.passwordProblem("x".repeat(63))).isEmpty();
        assertThat(WifiSecurity.SAE.passwordProblem("0123456789abcdef".repeat(4))).isPresent();
        assertThat(WifiSecurity.SAE.passwordProblem("1234567")).isPresent();
        assertThat(WifiSecurity.SAE.passwordProblem("Größe-1234")).isPresent();
        assertThat(WifiSecurity.SAE.passwordProblem(null)).contains("required for SAE");
        assertThat(new WifiCredentials("Nur-WPA3", WifiSecurity.SAE, "wpa3-only-pass", false).payload())
                .isEqualTo("WIFI:T:SAE;S:Nur-WPA3;P:wpa3-only-pass;;");
    }

    @Test
    void valuesInDoubleQuotesAreWarnedAboutWithoutQuotingThem() {
        assertThat(WifiWarnings.of("Gast", "geheim-123")).isEmpty();
        assertThat(WifiWarnings.of("\"Gast\"", null)).singleElement().asString().startsWith("ssid:");
        assertThat(WifiWarnings.of("Gast", "\"geheim-123\"")).singleElement().asString().startsWith("password:")
                .doesNotContain("geheim");
        assertThat(WifiWarnings.of("\"", "\"a\"b")).isEmpty();
        assertThat(WifiWarnings.of("\"Gast", "x\"")).isEmpty();
        // the payload stays the standard escaping, no device-specific change
        assertThat(new WifiCredentials("\"Gast\"", WifiSecurity.WPA, "\"geheim-123\"", false).payload())
                .isEqualTo("WIFI:T:WPA;S:\\\"Gast\\\";P:\\\"geheim-123\\\";;");
    }
}
