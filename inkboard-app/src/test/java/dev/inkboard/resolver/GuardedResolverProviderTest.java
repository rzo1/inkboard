package dev.inkboard.resolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The resolver guard with a stub built-in resolver (no DNS). */
class GuardedResolverProviderTest {

    private static InetAddressResolver.LookupPolicy any() {
        return InetAddressResolver.LookupPolicy.of(InetAddressResolver.LookupPolicy.IPV4
                | InetAddressResolver.LookupPolicy.IPV6);
    }

    private static InetAddressResolver stub(String... addresses) {
        return new InetAddressResolver() {
            @Override
            public Stream<InetAddress> lookupByName(String host, LookupPolicy policy) throws UnknownHostException {
                return Arrays.stream(addresses).map(text -> {
                    try {
                        return InetAddress.getByAddress(host, InetAddress.ofLiteral(text).getAddress());
                    } catch (UnknownHostException e) {
                        throw new IllegalStateException(e);
                    }
                });
            }

            @Override
            public String lookupByAddress(byte[] addr) {
                return "stub";
            }
        };
    }

    @Test
    void metadataAndLinkLocalAnswersAreRefusedInEveryNotation() {
        for (String address : List.of("169.254.169.254", "169.254.1.1", "::ffff:169.254.169.254", "fe80::1",
                "fd00:ec2::254", "100.100.100.200", "192.0.0.192", "::ffff:100.100.100.200", "64:ff9b::a9fe:a9fe",
                "::a9fe:a9fe", "2002:a9fe:a9fe::1", "64:ff9b:1::a9fe:a9fe", "::ffff:0:a9fe:a9fe")) {
            InetAddressResolver guarded = new GuardedResolverProvider.Guarded(stub("93.184.215.14", address));
            assertThatThrownBy(() -> guarded.lookupByName("rebind.example", any())).as(address)
                    .isInstanceOf(UnknownHostException.class).hasMessageContaining("resolver guard");
            // also for names the server itself uses: a metadata answer is never legitimate
            assertThatThrownBy(() -> guarded.lookupByName("localhost", any())).as(address)
                    .isInstanceOf(UnknownHostException.class);
        }
    }

    @Test
    void theResolverGuardUsesExactlyTheUrlGuardsMetadataAndLinkLocalClassification() throws Exception {
        for (String address : List.of("169.254.169.254", "fe80::1", "2002:a9fe:a9fe::1", "64:ff9b:1::a9fe:a9fe",
                "::ffff:0:a9fe:a9fe", "127.0.0.1", "fd12::1", "192.168.1.10", "93.184.215.14", "::", "0.0.0.0")) {
            InetAddress literal = InetAddress.ofLiteral(address);
            boolean urlGuardSaysMetadataOrLinkLocal = dev.inkboard.spi.net.UrlGuard.classify(literal)
                    .filter(r -> r == dev.inkboard.spi.net.BlockReason.CLOUD_METADATA
                            || r == dev.inkboard.spi.net.BlockReason.LINK_LOCAL).isPresent();
            assertThat(GuardedResolverProvider.blocked(literal)).as(address)
                    .isEqualTo(urlGuardSaysMetadataOrLinkLocal);
        }
    }

    /**
     * Loopback, unspecified, unique-local IPv6 and LAN answers pass <em>this</em> layer on purpose: it sees every lookup
     * of the JVM, also the server's own infrastructure (the PostgreSQL service {@code db}, which Docker's DNS answers
     * with an IPv6 ULA on a dual-stack network; {@code localhost} in development; LAN relays), and cannot tell them
     * from an outbound fetch. The URL guard refuses them for every outbound fetch.
     */
    @Test
    void loopbackUniqueLocalUnspecifiedAndLanAnswersPassBecauseTheUrlGuardOwnsThem() throws Exception {
        InetAddressResolver guarded = new GuardedResolverProvider.Guarded(
                stub("93.184.215.14", "192.168.1.10", "10.0.0.5", "172.16.3.4", "100.64.1.1", "2001:db8::1",
                        "127.0.0.1", "::1", "fdd0:0:0:3::3", "fc00::5", "0.0.0.0", "::"));
        assertThat(guarded.lookupByName("db", any()).map(InetAddress::getHostAddress).toList()).hasSize(12);
    }

    @Test
    void theMarkerNameAnswersTheMarkerAddress() throws Exception {
        InetAddressResolver guarded = new GuardedResolverProvider.Guarded(stub());
        assertThat(guarded.lookupByName(GuardedResolverProvider.MARKER_HOST, any()).toList())
                .singleElement().satisfies(a -> assertThat(a.getHostAddress())
                        .isEqualTo(GuardedResolverProvider.MARKER_ADDRESS));
        assertThat(GuardedResolverProvider.MARKER_HOST).isEqualTo(dev.inkboard.spi.net.ResolverGuard.MARKER_HOST);
        assertThat(GuardedResolverProvider.MARKER_ADDRESS)
                .isEqualTo(dev.inkboard.spi.net.ResolverGuard.MARKER_ADDRESS);
    }
}
