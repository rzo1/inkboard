package dev.inkboard.spi.net.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.net.FakeResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.net.http.OutboundHttpClient;
import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.spi.net.http.OutboundResponse;
import dev.inkboard.spi.net.http.OutboundTransport;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * M9 adversary (calendar/weather/outbound HTTP): a <b>public</b> origin can redirect Inkboard into the private LAN.
 *
 * <p>The installation policy ({@link UrlGuardPolicy#DEFAULT}) allows private IPv4 so that the owner can enter the URL
 * of a LAN mailcow directly. The redirect hop is checked with the same policy, so a third-party ICS feed (school
 * calendar, holidays, sports schedule) or any host on the redirect chain can make the server send blind GET (or CalDAV
 * REPORT) requests to LAN devices on every refresh, e.g. an unauthenticated IoT relay
 * {@code http://192.168.1.50/relay/0?turn=off}. The design states that the guard on the weather
 * path prevents exactly this ("a redirect from them could lead into the LAN"), which it does not.
 *
 * <p>Expected (Private Network Access semantics): a redirect may only lead to a private address if the fetch
 * <em>started</em> at a private address; a public start keeps the chain public. A LAN URL entered directly keeps
 * working (second test, which passes today and must keep passing).
 */
class M9PublicToPrivateRedirectAdversaryTest {

    /** Records requests; first answer redirects into the LAN, every further one is a 200. */
    static final class RedirectingTransport implements OutboundTransport {

        final List<URI> requested = Collections.synchronizedList(new ArrayList<>());
        private final String location;

        RedirectingTransport(String location) {
            this.location = location;
        }

        @Override
        public OutboundResponse exchange(OutboundRequest request, long deadlineNanos) {
            requested.add(request.uri());
            if (requested.size() == 1) {
                return new OutboundResponse(302, request.uri(), Map.of("Location", List.of(location)), new byte[0]);
            }
            return new OutboundResponse(200, request.uri(), Map.of(), "BEGIN:VCALENDAR".getBytes());
        }

        @Override
        public void close() {
        }
    }

    private final FakeResolver dns = new FakeResolver()
            .answer("feeds.example.org", "93.184.216.34")      // public third-party feed host
            .answer("opendata.dwd.de", "141.38.2.26")          // public
            .answer("mail.home.lan", "192.168.1.10");          // a LAN mailcow

    @Test
    void aPublicFeedCannotRedirectTheServerIntoThePrivateLan() {
        RedirectingTransport transport = new RedirectingTransport("http://192.168.1.50/relay/0?turn=off");
        OutboundHttpClient http = new OutboundHttpClient(new UrlGuard(UrlGuardPolicy.DEFAULT, dns), transport);

        Throwable failure = null;
        try {
            http.execute(OutboundRequest.get(URI.create("https://feeds.example.org/school.ics")));
        } catch (OutboundHttpException e) {
            failure = e;
        }

        assertThat(transport.requested)
                .as("the LAN device must never be contacted because a public host said so")
                .extracting(URI::getHost)
                .containsExactly("feeds.example.org");
        assertThat(failure).isInstanceOfSatisfying(OutboundHttpException.class,
                e -> assertThat(e.kind()).isEqualTo(OutboundHttpException.Kind.BLOCKED));
    }

    @Test
    void theDwdOriginCannotRedirectTheWeatherFetchIntoTheLanEither() {
        RedirectingTransport transport = new RedirectingTransport("http://10.0.0.1/cgi-bin/reboot");
        OutboundHttpClient http = new OutboundHttpClient(new UrlGuard(UrlGuardPolicy.DEFAULT, dns), transport);

        try {
            http.execute(OutboundRequest.get(URI.create(
                    "https://opendata.dwd.de/weather/local_forecasts/mos/MOSMIX_L/single_stations/10389/kml/"
                            + "MOSMIX_L_LATEST_10389.kmz")));
        } catch (OutboundHttpException e) {
            // expected
        }

        assertThat(transport.requested).extracting(URI::getHost).containsExactly("opendata.dwd.de");
    }

    @Test
    void aLanUrlEnteredDirectlyStillWorks() throws Exception {
        RedirectingTransport transport = new RedirectingTransport("https://mail.home.lan/SOGo/dav/max/Calendar/personal/");
        OutboundHttpClient http = new OutboundHttpClient(new UrlGuard(UrlGuardPolicy.DEFAULT, dns), transport);

        OutboundResponse response = http.execute(OutboundRequest.get(URI.create("http://mail.home.lan/SOGo/dav/max/")));

        assertThat(response.status()).isEqualTo(200);
        assertThat(transport.requested).hasSize(2);
    }
}
