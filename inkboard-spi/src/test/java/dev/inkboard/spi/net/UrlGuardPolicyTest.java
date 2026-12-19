package dev.inkboard.spi.net;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import org.junit.jupiter.api.Test;

/** The switchable parts of the policy; the always-blocked ranges stay blocked. */
class UrlGuardPolicyTest {

    @Test
    void loopbackIsBlockedByDefaultAndOnlyThatChangesWithTheSwitch() throws Exception {
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        InetAddress metadata = InetAddress.getByName("169.254.169.254");
        InetAddress lan = InetAddress.getByName("192.168.1.10");

        assertThat(UrlGuardPolicy.DEFAULT.refusal(loopback)).contains(BlockReason.LOOPBACK);
        UrlGuardPolicy dev = UrlGuardPolicy.DEFAULT.withLoopback(true);
        assertThat(dev.refusal(loopback)).isEmpty();
        assertThat(dev.refusal(InetAddress.getByName("::1"))).isEmpty();
        assertThat(dev.refusal(metadata)).isPresent();
        assertThat(dev.refusal(lan)).isEmpty();
        assertThat(dev.allowPrivateNetworks()).isTrue();
        assertThat(UrlGuardPolicy.PUBLIC_ONLY.refusal(lan)).contains(BlockReason.PRIVATE_NETWORK);
        assertThat(UrlGuardPolicy.PUBLIC_ONLY.refusal(InetAddress.getByName("93.184.216.34"))).isEmpty();
    }

    @Test
    void onlyThreeReasonsCanEverBeAllowed() {
        UrlGuardPolicy everything = new UrlGuardPolicy(true, true, true);
        for (BlockReason reason : BlockReason.values()) {
            boolean switchable = reason == BlockReason.PRIVATE_NETWORK || reason == BlockReason.UNIQUE_LOCAL
                    || reason == BlockReason.LOOPBACK;
            assertThat(everything.allows(reason)).as(reason.name()).isEqualTo(switchable);
        }
    }

    @Test
    void theGuardUsesThePolicyForLoopbackUrls() throws Exception {
        UrlGuard dev = new UrlGuard(UrlGuardPolicy.DEFAULT.withLoopback(true), host -> java.util.List.of(
                InetAddress.getByName("127.0.0.1")));
        assertThat(dev.check(java.net.URI.create("http://localhost:8099/x.ics")).addresses()).hasSize(1);
        UrlGuard prod = new UrlGuard(UrlGuardPolicy.DEFAULT, host -> java.util.List.of(
                InetAddress.getByName("127.0.0.1")));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> prod.check(java.net.URI.create("http://localhost/x")))
                .isInstanceOf(BlockedUrlException.class);
    }
}
