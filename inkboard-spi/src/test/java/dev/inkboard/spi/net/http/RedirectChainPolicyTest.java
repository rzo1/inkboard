package dev.inkboard.spi.net.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.inkboard.spi.net.BlockReason;
import dev.inkboard.spi.net.FakeResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Private Network Access semantics of the redirect chain: once a hop was public, the chain stays public. */
class RedirectChainPolicyTest {

    /** Answers each request with the next Location of the list, the last one with 200. */
    static final class Chain implements OutboundTransport {
        final List<URI> requested = new ArrayList<>();
        private final List<String> locations;

        Chain(String... locations) {
            this.locations = List.of(locations);
        }

        @Override
        public synchronized OutboundResponse exchange(OutboundRequest request, long deadlineNanos) {
            int i = requested.size();
            requested.add(request.uri());
            if (i < locations.size()) {
                return new OutboundResponse(302, request.uri(), Map.of("Location", List.of(locations.get(i))),
                        new byte[0]);
            }
            return new OutboundResponse(200, request.uri(), Map.of(), new byte[0]);
        }

        @Override
        public void close() {
        }
    }

    private final FakeResolver dns = new FakeResolver()
            .answer("lan.example", "192.168.1.10")
            .answer("lan2.example", "10.0.0.2")
            .answer("public.example", "93.184.216.34")
            .answer("cdn.example", "203.0.113.7")
            .answer("mixed.example", "93.184.216.34", "192.168.1.11");

    private OutboundHttpClient client(Chain chain, UrlGuardPolicy policy) {
        return new OutboundHttpClient(new UrlGuard(policy, dns), chain);
    }

    @Test
    void publicToPublicToLanIsBlockedAtTheLanHop() {
        Chain chain = new Chain("https://cdn.example/a", "http://lan.example/x");
        OutboundHttpException e = catchThrowableOfType(OutboundHttpException.class,
                () -> client(chain, UrlGuardPolicy.DEFAULT).execute(OutboundRequest.get(URI.create("https://public.example/"))));
        assertThat(e.kind()).isEqualTo(OutboundHttpException.Kind.BLOCKED);
        assertThat(e.blockReason()).isEqualTo(BlockReason.PRIVATE_NETWORK);
        assertThat(chain.requested).extracting(URI::getHost).containsExactly("public.example", "cdn.example");
    }

    @Test
    void lanToPublicToLanIsBlockedBecauseThePublicHopIssuedTheRedirect() {
        Chain chain = new Chain("https://public.example/", "http://lan2.example/x");
        OutboundHttpException e = catchThrowableOfType(OutboundHttpException.class,
                () -> client(chain, UrlGuardPolicy.DEFAULT).execute(OutboundRequest.get(URI.create("http://lan.example/"))));
        assertThat(e.kind()).isEqualTo(OutboundHttpException.Kind.BLOCKED);
        assertThat(chain.requested).extracting(URI::getHost).containsExactly("lan.example", "public.example");
    }

    @Test
    void lanToLanAndLanToPublicWork() throws Exception {
        Chain chain = new Chain("http://lan2.example/a", "https://public.example/b");
        OutboundResponse response = client(chain, UrlGuardPolicy.DEFAULT)
                .execute(OutboundRequest.get(URI.create("http://lan.example/")));
        assertThat(response.status()).isEqualTo(200);
        assertThat(chain.requested).hasSize(3);
    }

    @Test
    void aMixedAnswerIsNotPublicSoTheInstallationPolicyStays() throws Exception {
        // a host that answers with a LAN address can already be reached in the LAN directly; no new capability
        Chain chain = new Chain("http://lan.example/a");
        assertThat(client(chain, UrlGuardPolicy.DEFAULT).execute(OutboundRequest.get(URI.create("http://mixed.example/")))
                .status()).isEqualTo(200);
    }

    @Test
    void theLoopbackSwitchSurvivesThePublicChain() throws Exception {
        Chain chain = new Chain("http://127.0.0.1:9/feed");
        assertThat(client(chain, UrlGuardPolicy.DEFAULT.withLoopback(true))
                .execute(OutboundRequest.get(URI.create("https://public.example/"))).status()).isEqualTo(200);
        Chain lan = new Chain("http://lan.example/feed");
        assertThat(catchThrowableOfType(OutboundHttpException.class,
                () -> client(lan, UrlGuardPolicy.DEFAULT.withLoopback(true))
                        .execute(OutboundRequest.get(URI.create("https://public.example/")))).kind())
                .isEqualTo(OutboundHttpException.Kind.BLOCKED);
    }

    @Test
    void checkWithAnExplicitPolicyOverridesTheGuardsOwn() throws Exception {
        UrlGuard guard = new UrlGuard(UrlGuardPolicy.DEFAULT, dns);
        assertThat(guard.check(URI.create("http://lan.example/")).allPublic()).isFalse();
        assertThat(guard.check(URI.create("http://public.example/")).allPublic()).isTrue();
        assertThat(catchThrowableOfType(dev.inkboard.spi.net.BlockedUrlException.class,
                () -> guard.check(URI.create("http://lan.example/"), UrlGuardPolicy.PUBLIC_ONLY)).reason())
                .isEqualTo(BlockReason.PRIVATE_NETWORK);
        assertThat(guard.withPolicy(UrlGuardPolicy.PUBLIC_ONLY).policy()).isEqualTo(UrlGuardPolicy.PUBLIC_ONLY);
    }
}
