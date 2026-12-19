package dev.inkboard.resolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.net.BlockReason;
import dev.inkboard.spi.net.OutboundHostRegistry;
import dev.inkboard.spi.net.UrlGuardPolicy;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Outbound fetch hosts get the full URL policy at connect time; infrastructure names keep resolving. */
class OutboundHostsTest {

    @AfterEach
    void clear() {
        OutboundHosts.clear();
    }

    private static InetAddressResolver.LookupPolicy any() {
        return InetAddressResolver.LookupPolicy.of(InetAddressResolver.LookupPolicy.IPV4
                | InetAddressResolver.LookupPolicy.IPV6);
    }

    private static InetAddressResolver guarded(String... answer) {
        return new GuardedResolverProvider.Guarded(new InetAddressResolver() {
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
        });
    }

    @Test
    void theSpiBridgeReachesTheRegistryOfThisClassLoader() {
        assertThat(OutboundHostRegistry.available()).isTrue();
        OutboundHostRegistry.register("Feed.Example.ORG.", UrlGuardPolicy.DEFAULT);
        assertThat(OutboundHosts.isRegistered("feed.example.org")).as("lower-cased, trailing dot removed").isTrue();
    }

    @Test
    void aRegisteredNameGetsTheFullPolicyForEveryAnswer() throws Exception {
        OutboundHostRegistry.register("feed.example.org", UrlGuardPolicy.DEFAULT);
        for (String address : List.of("127.0.0.1", "::1", "fd12::1", "0.0.0.0", "::", "224.0.0.1")) {
            assertThatThrownBy(() -> guarded(address).lookupByName("FEED.example.org.", any())).as(address)
                    .isInstanceOf(UnknownHostException.class).hasMessageContaining("outbound fetch host");
        }
        // private LAN is allowed by the default policy (a self-hosted CalDAV server)
        assertThat(guarded("192.168.1.10").lookupByName("feed.example.org", any()).toList()).hasSize(1);
        assertThat(guarded("93.184.215.14").lookupByName("feed.example.org", any()).toList()).hasSize(1);
    }

    @Test
    void theLoopbackTestFlagOfThePolicyIsHonoured() throws Exception {
        OutboundHostRegistry.register("stub.example", UrlGuardPolicy.DEFAULT.withLoopback(true));
        assertThat(guarded("127.0.0.1").lookupByName("stub.example", any()).toList()).hasSize(1);
        assertThatThrownBy(() -> guarded("fd00::1").lookupByName("stub.example", any()))
                .isInstanceOf(UnknownHostException.class);
    }

    @Test
    void unregisteredAndExemptNamesKeepResolving() throws Exception {
        assertThat(guarded("172.18.0.3", "fdd0:0:0:3::3").lookupByName("db", any()).toList()).hasSize(2);
        OutboundHostRegistry.exempt("db");
        OutboundHostRegistry.register("db", UrlGuardPolicy.DEFAULT); // a user enters http://db/ as a feed URL
        assertThat(OutboundHosts.isRegistered("db")).isFalse();
        assertThat(guarded("fdd0:0:0:3::3").lookupByName("db", any()).toList()).hasSize(1);
        OutboundHostRegistry.register("localhost", UrlGuardPolicy.DEFAULT);
        assertThat(guarded("127.0.0.1").lookupByName("localhost", any()).toList()).hasSize(1);
    }

    @Test
    void theRegistryIsBounded() {
        for (int i = 0; i < OutboundHosts.MAX_NAMES + 50; i++) {
            OutboundHosts.register("h" + i + ".example", true, false, false);
        }
        assertThat(OutboundHosts.size()).isEqualTo(OutboundHosts.MAX_NAMES);
        assertThat(OutboundHosts.isRegistered("h0.example")).as("least recently used dropped").isFalse();
        assertThat(OutboundHosts.isRegistered("h" + (OutboundHosts.MAX_NAMES + 49) + ".example")).isTrue();
    }

    @Test
    void theRegistryJudgesExactlyAsUrlGuardPolicy() {
        for (UrlGuardPolicy policy : List.of(UrlGuardPolicy.DEFAULT, UrlGuardPolicy.PUBLIC_ONLY,
                UrlGuardPolicy.DEFAULT.withLoopback(true), new UrlGuardPolicy(true, true, false))) {
            OutboundHostRegistry.register("p.example", policy);
            for (String literal : List.of("127.0.0.1", "10.0.0.1", "fd00::1", "169.254.169.254", "0.0.0.0",
                    "93.184.215.14", "224.0.0.1", "100.64.0.1")) {
                InetAddress address = InetAddress.ofLiteral(literal);
                java.util.Optional<BlockReason> expected = policy.refusal(address);
                assertThat(OutboundHosts.refusal("p.example", address)).as(policy + " " + literal)
                        .isEqualTo(expected);
            }
        }
    }
}
