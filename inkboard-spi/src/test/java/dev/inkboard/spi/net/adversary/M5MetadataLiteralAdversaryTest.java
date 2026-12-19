package dev.inkboard.spi.net.adversary;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.net.BlockedUrlException;
import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import java.net.URI;
import org.junit.jupiter.api.Test;

/**
 * M5 adversary, round 1 (MINOR, opt-in): the M5 resolver guard ({@code GuardedResolverProvider}) treats
 * {@code 100.100.100.200} (Alibaba Cloud metadata) as a metadata address, but it only sees <em>names</em>: an IP
 * literal never reaches a resolver provider. The URL guard, which does see literals, classifies it as
 * {@code PRIVATE_NETWORK} (100.64.0.0/10) and the default policy allows private networks. Live probe against
 * {@code tomee:run}: provider base URL {@code http://100.100.100.200} → stop search connected and ended in
 * "timeout calling http://100.100.100.200/XML_STOPFINDER_REQUEST" (502), while {@code 169.254.169.254} in every
 * notation is refused up front. Expected: both layers block the same metadata set.
 */
class M5MetadataLiteralAdversaryTest {

    @Test
    void theUrlGuardBlocksTheMetadataLiteralTheResolverGuardBlocks() {
        UrlGuard guard = new UrlGuard(UrlGuardPolicy.DEFAULT, HostResolver.system());
        assertThatThrownBy(() -> guard.check(URI.create("http://100.100.100.200/XML_DM_REQUEST")))
                .isInstanceOf(BlockedUrlException.class);
    }
}
