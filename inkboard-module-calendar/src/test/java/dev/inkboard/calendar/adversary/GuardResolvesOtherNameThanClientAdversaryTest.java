package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.http.CalendarHttpRequest;
import dev.inkboard.calendar.http.OutboundCalendarHttp;
import dev.inkboard.calendar.testsupport.CalendarHttps;
import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.calendar.testsupport.FakeHttp;
import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The documented DNS-rebinding mitigation ("guard and HttpClient share the JVM InetAddress
 * cache, so the connect normally uses the checked addresses", UrlGuard javadoc)
 * does not hold: {@code UrlGuard.hostOf} lower-cases the host and strips trailing dots before
 * resolving, but the unchanged URI goes to the transport, and {@code HttpClient} resolves
 * {@code uri.getHost()} as written. The JVM address cache is keyed by the exact host string
 * (verified on JDK 25 with {@code -Djdk.net.hosts.file}: after caching {@code rebind.test}, a lookup
 * of {@code REBIND.test} is a cache miss and goes to the name service again). DNS itself is
 * case-insensitive, so an attacker-controlled name with TTL 0 answers the guard's query with a public
 * address and the client's second query with 127.0.0.1 or 169.254.169.254, deterministically, not
 * as a race. The name can arrive via a redirect from any subscribed feed host
 * ({@code Location: http://Rebind.Attacker.example./}), so it does not need the admin to type it.
 *
 * <p>Expected: every request handed to the transport targets exactly the host string the guard
 * resolved (for example: pass the normalized URI on, or resolve {@code uri.getHost()} unchanged).
 */
class GuardResolvesOtherNameThanClientAdversaryTest {

    private final List<String> resolved = new ArrayList<>();
    private final HostResolver recordingDns = host -> {
        resolved.add(host);
        return List.of(InetAddress.ofLiteral("203.0.113.10"));
    };
    private final FakeHttp transport = new FakeHttp();
    private final OutboundCalendarHttp http =
            CalendarHttps.guarded(transport, new UrlGuard(UrlGuardPolicy.DEFAULT, recordingDns));

    @Test
    void transportReceivesTheSameHostStringTheGuardResolved() {
        transport.respond(200, "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n");

        http.execute(CalendarHttpRequest.get(URI.create("https://Rebind.Attacker.example./feed.ics"), Map.of()));

        assertThat(resolved).contains(transport.last().uri().getHost());
    }

    @Test
    void redirectTargetIsFetchedWithTheHostStringTheGuardResolved() {
        transport.redirect(302, "http://Rebind.Attacker.example./x.ics")
                .respond(200, "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n");

        http.execute(CalendarHttpRequest.get(URI.create("https://feeds.example.org/school.ics"), Map.of()));

        assertThat(resolved).contains(transport.last().uri().getHost());
    }
}
