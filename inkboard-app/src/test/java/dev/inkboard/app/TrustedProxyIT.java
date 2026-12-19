package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

/**
 * E2E: HTTPS terminated by a trusted reverse proxy. The proxy (here: the test itself on 127.0.0.1,
 * listed in {@code inkboard.trusted.proxies}) reports {@code X-Forwarded-Proto: https}; only then the
 * session cookie gets {@code Secure}. Plain HTTP through the same address keeps working without it.
 */
class TrustedProxyIT {

    @Test
    void theCookieIsSecureOnlyForHttpsReportedByATrustedProxy() throws Exception {
        System.setProperty("inkboard.trusted.proxies", "127.0.0.1, ::1, 0:0:0:0:0:0:0:1");
        try (EmbeddedInkboard server = EmbeddedInkboard.start()) {
            ApiClient https = server.client();
            HttpResponse<String> viaProxy = https.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD,
                    "X-Forwarded-Proto", "https", "X-Forwarded-For", "192.168.1.40");
            assertThat(viaProxy.statusCode()).as(viaProxy.body()).isEqualTo(200);
            assertThat(viaProxy.headers().firstValue("Set-Cookie").orElseThrow())
                    .contains("HttpOnly", "SameSite=Strict").endsWith("; Secure");

            ApiClient http = server.client();
            HttpResponse<String> plain = http.login(EmbeddedInkboard.BOOTSTRAP_PASSWORD);
            assertThat(plain.statusCode()).isEqualTo(200);
            assertThat(plain.headers().firstValue("Set-Cookie").orElseThrow())
                    .contains("HttpOnly", "SameSite=Strict").doesNotContain("Secure");
            assertThat(http.get("/api/admin/session").body()).contains("\"authenticated\":true");

            // failed logins are attributed to the forwarded client, not to the proxy
            http.login("wrong", "X-Forwarded-For", "192.168.1.77");
            assertThat(server.output()).contains("Failed admin login from 192.168.1.77")
                    .contains("Trusting X-Forwarded-Proto/X-Forwarded-For from");
        } finally {
            System.clearProperty("inkboard.trusted.proxies");
        }
    }
}
