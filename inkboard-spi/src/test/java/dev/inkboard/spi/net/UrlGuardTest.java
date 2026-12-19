package dev.inkboard.spi.net;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class UrlGuardTest {

    private final FakeResolver dns = new FakeResolver()
            .answer("mail.example.org", "203.0.113.10")
            .answer("lan-mailcow.example.org", "192.168.178.20")
            .answer("ula.example.org", "fd12:3456:789a::10")
            .answer("rebind.example.org", "203.0.113.11", "127.0.0.1")
            .answer("metadata.example.org", "169.254.169.254")
            .answer("dual.example.org", "203.0.113.12", "2001:db8::12");

    private final UrlGuard guard = new UrlGuard(UrlGuardPolicy.DEFAULT, dns);
    private final UrlGuard strict = new UrlGuard(UrlGuardPolicy.PUBLIC_ONLY, dns);

    private static BlockReason reasonOf(UrlGuard guard, String url) {
        try {
            guard.check(URI.create(url));
            return null;
        } catch (BlockedUrlException e) {
            return e.reason();
        }
    }

    @Test
    void publicHttpsUrlPassesWithTheCheckedAddresses() throws Exception {
        UrlGuard.CheckedUrl checked = guard.check(
                URI.create("https://mail.example.org/SOGo/dav/max/Calendar/personal/"));

        assertThat(checked.uri().getHost()).isEqualTo("mail.example.org");
        assertThat(checked.addresses()).containsExactly(InetAddress.ofLiteral("203.0.113.10"));
    }

    @Test
    void plainHttpAndCustomPortsAreAllowed() {
        assertThat(reasonOf(guard, "http://mail.example.org:8443/cal.ics")).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://mail.example.org/cal.ics", "file:///etc/passwd", "webcal://mail.example.org/x",
            "gopher://mail.example.org/", "jar:file:/x!/y", "mailto:a@example.org", "/relative/path"})
    void onlyHttpAndHttpsAreAllowed(String url) {
        assertThat(reasonOf(guard, url)).isEqualTo(BlockReason.SCHEME);
    }

    @Test
    void credentialsInTheUrlAreRejected() {
        assertThatThrownBy(() -> guard.check(URI.create("https://max:geheim@mail.example.org/cal.ics")))
                .isInstanceOf(BlockedUrlException.class)
                .hasMessageNotContaining("geheim")
                .extracting(e -> ((BlockedUrlException) e).reason())
                .isEqualTo(BlockReason.CREDENTIALS_IN_URL);
    }

    @Test
    void urlWithoutHostIsRejected() {
        assertThat(reasonOf(guard, "https:///cal.ics")).isEqualTo(BlockReason.NO_HOST);
        assertThat(reasonOf(guard, "https://bad_host_name/cal.ics")).isEqualTo(BlockReason.NO_HOST);
    }

    @Test
    void unresolvableHostIsReported() {
        assertThat(reasonOf(guard, "https://nowhere.invalid/cal.ics")).isEqualTo(BlockReason.UNKNOWN_HOST);
    }

    @ParameterizedTest
    @CsvSource({
            "http://127.0.0.1/, LOOPBACK",
            "http://127.1.2.3:8080/, LOOPBACK",
            "http://[::1]/, LOOPBACK",
            "http://0.0.0.0/, UNSPECIFIED",
            "http://0.1.2.3/, UNSPECIFIED",
            "http://[::]/, UNSPECIFIED",
            "http://169.254.169.254/latest/meta-data/, CLOUD_METADATA",
            "http://metadata.example.org/, CLOUD_METADATA",
            "http://169.254.1.1/, LINK_LOCAL",
            "http://[fe80::1]/, LINK_LOCAL",
            "http://[febf::1]/, LINK_LOCAL",
            "http://224.0.0.1/, MULTICAST",
            "http://239.255.255.250/, MULTICAST",
            "http://[ff02::1]/, MULTICAST",
            "http://255.255.255.255/, RESERVED",
            "http://240.0.0.1/, RESERVED",
            "http://[fc00::1]/, UNIQUE_LOCAL",
            "http://[fd00:ec2::254]/, CLOUD_METADATA",
            "http://ula.example.org/, UNIQUE_LOCAL",
            "http://[fec0::1]/, UNIQUE_LOCAL",
            "http://[::ffff:127.0.0.1]/, LOOPBACK",
            "http://[::ffff:169.254.169.254]/, CLOUD_METADATA",
            "http://[::127.0.0.1]/, LOOPBACK",
            "http://[64:ff9b::7f00:1]/, LOOPBACK",
            "http://[2002:a9fe:a9fe::1]/, CLOUD_METADATA",
            "http://[2002:7f00:1::1]/, LOOPBACK",
            "http://[::ffff:0:7f00:1]/, LOOPBACK",
            "http://192.0.0.192/, CLOUD_METADATA",
            "http://100.100.100.200/, CLOUD_METADATA",
            "http://[::ffff:100.100.100.200]/, CLOUD_METADATA",
            "http://[64:ff9b::6464:64c8]/, CLOUD_METADATA",
            "http://192.0.0.1/, RESERVED",
            "http://198.18.0.1/, RESERVED",
            "http://198.19.255.254/, RESERVED",
            "http://[::ffff:198.18.0.1]/, RESERVED",
            "http://[::ffff:0:a9fe:a9fe]/, CLOUD_METADATA",
            "http://[64:ff9b:1::7f00:1]/, LOOPBACK",
            "http://[64:ff9b:1::a9fe:a9fe]/, CLOUD_METADATA",
            "http://[64:ff9b:1:7f00:0:100::]/, LOOPBACK"
    })
    void dangerousAddressesAreAlwaysBlocked(String url, BlockReason expected) {
        assertThat(reasonOf(guard, url)).isEqualTo(expected);
        assertThat(reasonOf(strict, url)).isEqualTo(expected);
        if (expected != BlockReason.UNIQUE_LOCAL) {
            // not even the most permissive policy lets these through
            assertThat(reasonOf(new UrlGuard(new UrlGuardPolicy(true, true), dns), url)).isEqualTo(expected);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://10.0.0.5/", "http://172.16.0.1/", "http://172.31.255.254/", "http://192.168.1.10/",
            "http://100.64.0.1/", "http://lan-mailcow.example.org/SOGo/dav/", "http://[::ffff:192.168.1.10]/"})
    void privateLanRangesAreAllowedByDefaultAndBlockedWhenConfigured(String url) {
        assertThat(reasonOf(guard, url)).isNull();
        assertThat(reasonOf(strict, url)).isEqualTo(BlockReason.PRIVATE_NETWORK);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://172.15.255.255/", "http://172.32.0.1/", "http://100.63.255.255/",
            "http://100.128.0.1/", "http://11.0.0.1/", "http://192.169.0.1/", "http://[2001:db8::1]/",
            "http://[2002:cb00:710a::1]/", "http://[64:ff9b:1::cb00:710a]/", "http://[::ffff:0:cb00:710a]/", "http://192.0.1.1/",
            "http://192.0.2.1/", "http://198.17.255.255/", "http://198.20.0.1/"})
    void addressesJustOutsideThePrivateRangesArePublic(String url) {
        assertThat(reasonOf(strict, url)).isNull();
    }

    @Test
    void uniqueLocalIpv6CanBeAllowedSeparately() {
        UrlGuard allowUla = new UrlGuard(new UrlGuardPolicy(false, true), dns);

        assertThat(reasonOf(allowUla, "http://ula.example.org/")).isNull();
        assertThat(reasonOf(allowUla, "http://192.168.1.1/")).isEqualTo(BlockReason.PRIVATE_NETWORK);
        assertThat(reasonOf(allowUla, "http://[fe80::1]/")).isEqualTo(BlockReason.LINK_LOCAL);
    }

    @Test
    void aHostWithOneBadAddressAmongGoodOnesIsBlocked() {
        assertThatThrownBy(() -> guard.check(URI.create("https://rebind.example.org/cal.ics")))
                .isInstanceOf(BlockedUrlException.class)
                .hasMessageContaining("rebind.example.org")
                .hasMessageContaining("127.0.0.1")
                .hasMessageContaining("loopback");
    }

    @Test
    void allAddressesOfADualStackHostAreChecked() throws Exception {
        assertThat(guard.check(URI.create("https://dual.example.org/")).addresses()).hasSize(2);
    }

    @Test
    void hostIsResolvedExactlyAsWrittenSoThatGuardAndClientShareTheAddressCache() throws Exception {
        java.util.List<String> asked = new java.util.ArrayList<>();
        UrlGuard recording = new UrlGuard(UrlGuardPolicy.DEFAULT, host -> {
            asked.add(host);
            return java.util.List.of(InetAddress.ofLiteral("203.0.113.10"));
        });

        recording.check(URI.create("https://MAIL.Example.ORG./cal.ics"));
        recording.check(URI.create("HTTPS://mail.example.org/cal.ics"));
        recording.check(URI.create("https://[2001:db8::1]/cal.ics"));

        assertThat(asked).containsExactly("MAIL.Example.ORG.", "mail.example.org", "2001:db8::1");
    }

    @Test
    void classifyIsPolicyIndependent() {
        assertThat(UrlGuard.classify(InetAddress.ofLiteral("8.8.8.8"))).isEmpty();
        assertThat(UrlGuard.classify(InetAddress.ofLiteral("10.1.2.3"))).contains(BlockReason.PRIVATE_NETWORK);
        assertThat(UrlGuard.classify(InetAddress.ofLiteral("2a00:1450:4001::1"))).isEmpty();
    }

    @Test
    void defaultsAllowThePrivateLanAndBlockUniqueLocalIpv6() {
        assertThat(UrlGuardPolicy.DEFAULT.allowPrivateNetworks()).isTrue();
        assertThat(UrlGuardPolicy.DEFAULT.allowUniqueLocalIpv6()).isFalse();
        assertThat(UrlGuard.withDefaults().policy()).isEqualTo(UrlGuardPolicy.DEFAULT);
    }
}
