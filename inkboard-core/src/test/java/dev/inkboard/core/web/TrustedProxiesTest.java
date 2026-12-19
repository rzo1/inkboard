package dev.inkboard.core.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.auth.SessionCookie;
import org.junit.jupiter.api.Test;

class TrustedProxiesTest {

    private final TrustedProxies none = new TrustedProxies("");
    private final TrustedProxies proxy = new TrustedProxies(" 192.168.1.2, fd00::1 ,not-an-ip");

    @Test
    void plainHttpIsNotSecureAndDirectHttpsIs() {
        assertThat(none.secure("http", "192.168.1.50", null)).isFalse();
        assertThat(none.secure("https", "192.168.1.50", null)).isTrue();
        assertThat(proxy.secure("HTTPS", "10.0.0.1", null)).isTrue();
    }

    @Test
    void forwardedProtoCountsOnlyFromATrustedProxy() {
        assertThat(none.secure("http", "192.168.1.2", "https")).as("default trusts no proxy").isFalse();
        assertThat(proxy.secure("http", "192.168.1.66", "https")).as("forged by a client").isFalse();
        assertThat(proxy.secure("http", "192.168.1.2", "https")).isTrue();
        assertThat(proxy.secure("http", "FD00::1", "https")).isTrue();
        assertThat(proxy.secure("http", "192.168.1.2", "http")).isFalse();
        assertThat(proxy.secure("http", "192.168.1.2", "https, http")).isTrue();
        assertThat(proxy.secure("http", "192.168.1.2", null)).isFalse();
    }

    @Test
    void theClientAddressComesFromForwardedForOnlyBehindATrustedProxy() {
        assertThat(none.client("192.168.1.2", "1.2.3.4")).isEqualTo("192.168.1.2");
        assertThat(proxy.client("192.168.1.2", "6.6.6.6, 192.168.1.40")).isEqualTo("192.168.1.40");
        assertThat(proxy.client("192.168.1.66", "1.2.3.4")).isEqualTo("192.168.1.66");
        assertThat(proxy.client("192.168.1.2", "<script>")).isEqualTo("192.168.1.2");
        assertThat(none.client(null, null)).isEqualTo("unknown");
    }

    @Test
    void invalidEntriesAreIgnored() {
        assertThat(TrustedProxies.parse(" 192.168.1.2, fd00::1 ,not-an-ip,,")).containsExactlyInAnyOrder(
                "192.168.1.2", "fd00::1");
        assertThat(TrustedProxies.parse(null)).isEmpty();
    }

    @Test
    void theCookieIsSecureOnlyWhenAskedFor() {
        String http = SessionCookie.set("abc", false);
        String https = SessionCookie.set("abc", true);

        assertThat(http).startsWith("inkboard_session=abc;").contains("; HttpOnly", "; SameSite=Strict", "; Path=/")
                .doesNotContain("Secure");
        assertThat(https).contains("; HttpOnly", "; SameSite=Strict").endsWith("; Secure");
        assertThat(SessionCookie.clear(false)).contains("Max-Age=0").doesNotContain("Secure");
    }
}
