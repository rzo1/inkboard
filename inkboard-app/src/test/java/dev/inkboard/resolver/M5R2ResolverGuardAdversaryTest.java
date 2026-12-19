package dev.inkboard.resolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.net.BlockReason;
import dev.inkboard.spi.net.UrlGuard;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * M5 adversary, round 2: the JVM-wide resolver guard as {@code GuardedResolverProvider.get} builds it (in this
 * package because the JDK's provider {@code Configuration} is sealed and the guard class is package-private).
 */
class M5R2ResolverGuardAdversaryTest {

    private static InetAddressResolver.LookupPolicy any() {
        return InetAddressResolver.LookupPolicy.of(InetAddressResolver.LookupPolicy.IPV4
                | InetAddressResolver.LookupPolicy.IPV6);
    }

    /** The guard as the JDK builds it: built-in resolver stubbed, own host name "inkboard-7f3a". */
    private static InetAddressResolver guarded(String... answer) {
        InetAddressResolver builtin = new InetAddressResolver() {
            @Override
            public Stream<InetAddress> lookupByName(String host, LookupPolicy policy) {
                return Arrays.stream(answer).map(text -> {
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
        // the provider's Configuration is sealed: build the guard as GuardedResolverProvider.get does
        return new GuardedResolverProvider.Guarded(builtin, false, Set.of("localhost", "inkboard-7f3a"));
    }

    /**
     * MAJOR. The resolver guard applies the <em>outbound-fetch</em> policy to every name lookup of the JVM, including
     * infrastructure the application itself must reach. The compose setup makes PostgreSQL a second service reached
     * by its service name ({@code jdbc:postgresql://db:5432/inkboard}). On a dual-stack Docker network (compose
     * {@code enable_ipv6}, or a daemon with an IPv6 ULA address pool such as {@code fdd0::/48}) Docker's DNS answers
     * {@code db} with its IPv4 <em>and</em> a unique-local IPv6 address; the guard then refuses the whole lookup
     * ("resolves to a unique-local address"), so pgJDBC ({@code new InetSocketAddress(host, port)}) cannot connect:
     * readiness fails and the app is down. Only {@code localhost} and the own host name are exempt. The same holds
     * for any LAN service with a ULA AAAA record that the container itself needs (SMTP relay, proxy, ...).
     *
     * <p>Expected: a name the application uses for its own infrastructure resolves; ULA/loopback refusals belong to the
     * URL guard, which knows that a lookup is an outbound fetch (or the guard exempts the configured DB host).
     */
    @Test
    void theDatabaseServiceNameOnADualStackDockerNetworkMustResolve() throws Exception {
        InetAddressResolver resolver = guarded("172.18.0.3", "fdd0:0:0:3::3");
        assertThat(resolver.lookupByName("db", any()).toList()).hasSize(2);
    }

    /**
     * MINOR (opt-in). "One metadata set in both guards" (documented design) does not hold: the URL guard
     * classifies these notations of 169.254.169.254 as metadata (6to4 {@code 2002::/16}, local-use NAT64
     * {@code 64:ff9b:1::/48}, IPv4-translated {@code ::ffff:0:a.b.c.d}), the resolver guard lets a rebinding answer
     * with them through, so the connect-time check misses what the check-time guard refuses.
     */
    @Test
    void everyNotationTheUrlGuardCallsMetadataIsRefusedByTheResolverGuardToo() throws Exception {
        for (String address : List.of("2002:a9fe:a9fe::1", "64:ff9b:1::a9fe:a9fe", "::ffff:0:a9fe:a9fe")) {
            assertThat(UrlGuard.classify(InetAddress.ofLiteral(address))).as(address)
                    .hasValue(BlockReason.CLOUD_METADATA);
            InetAddressResolver resolver = guarded("93.184.215.14", address);
            assertThatThrownBy(() -> resolver.lookupByName("rebind.example", any())).as(address)
                    .isInstanceOf(UnknownHostException.class);
        }
    }
}
