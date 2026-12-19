package dev.inkboard.resolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * M5 adversary, round 3 (MINOR, opt-in): DNS rebinding to loopback after the URL check.
 *
 * <p>{@code java.net.http.HttpClient} resolves the host again when it connects (the URL guard's javadoc says so).
 * Both lookups go through the JVM-wide resolver, i.e. {@code GuardedResolverProvider.Guarded}. Since round 2 that
 * layer lets loopback answers through ("the URL guard's job"), but the URL guard only sees the <em>first</em>
 * answer. So an attacker-controlled DNS name whose first answer is public and whose second answer is
 * {@code 127.0.0.1} passes the URL check and then the connect-time lookup. The JDK address cache (30 s) usually
 * makes both lookups share one answer, but not when the entry expires between check and connect (the 30 s
 * prefetch tick equals the 30 s cache TTL, and several stops of one provider host are refreshed on alternating
 * ticks, so the check regularly hits an entry that is about to expire) or when {@code networkaddress.cache.ttl=0}.
 *
 * <p>This test models exactly that sequence with the production classes: the check-time lookup and the
 * connect-time lookup both go through {@code Guarded}, wrapped around a rebinding stub DNS.
 */
class M5R3RebindingAdversaryTest {

    /** First answer public, every later answer loopback (TTL 0 on the attacker's DNS). */
    private static InetAddressResolver rebinding() {
        AtomicInteger calls = new AtomicInteger();
        return new InetAddressResolver() {
            @Override
            public Stream<InetAddress> lookupByName(String host, LookupPolicy policy) throws UnknownHostException {
                String answer = calls.getAndIncrement() == 0 ? "93.184.215.14" : "127.0.0.1";
                return Stream.of(InetAddress.getByAddress(host, InetAddress.ofLiteral(answer).getAddress()));
            }

            @Override
            public String lookupByAddress(byte[] addr) {
                return "stub";
            }
        };
    }

    private static InetAddressResolver.LookupPolicy any() {
        return InetAddressResolver.LookupPolicy.of(InetAddressResolver.LookupPolicy.IPV4
                | InetAddressResolver.LookupPolicy.IPV6);
    }

    @Test
    void aRebindingAnswerToLoopbackAfterThePassedUrlCheckMustBeRefusedAtConnectTime() throws Exception {
        InetAddressResolver jvmResolver = new GuardedResolverProvider.Guarded(rebinding());
        UrlGuard urlGuard = new UrlGuard(UrlGuardPolicy.DEFAULT,
                host -> jvmResolver.lookupByName(host, any()).toList());

        // check time: the attacker's name answers a public address, the URL guard passes it
        UrlGuard.CheckedUrl checked = urlGuard.check(URI.create("https://efa.attacker.example/nvbw/"));
        assertThat(checked.addresses()).extracting(InetAddress::getHostAddress).containsExactly("93.184.215.14");

        // connect time: HttpClient resolves the same name again (cache entry expired); answer 127.0.0.1
        assertThatThrownBy(() -> {
            List<InetAddress> connectTo = jvmResolver.lookupByName("efa.attacker.example", any()).toList();
            throw new AssertionError("connect-time lookup passed the resolver guard: " + connectTo
                    + " (the HTTP client would now connect to the container's loopback)");
        }).as("a loopback answer for an outbound fetch must be refused after the URL check too")
                .isInstanceOf(UnknownHostException.class);
    }
}
