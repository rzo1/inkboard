package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.inkboard.calendar.caldav.CalDavClient;
import dev.inkboard.calendar.http.CalendarFetchException;
import dev.inkboard.calendar.http.Credentials;
import dev.inkboard.calendar.http.OutboundCalendarHttp;
import dev.inkboard.calendar.testsupport.FakeResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.net.http.OutboundHttpClient;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.spi.net.http.OutboundResponse;
import dev.inkboard.spi.net.http.OutboundTransport;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * M9 adversary (MINOR): mailcow's nginx answers {@code http://} with {@code 301} to the same path on {@code https://}.
 * The shared client follows it and (correctly, per the Fetch standard) drops {@code Authorization} because the
 * origin changed; the server then answers 401 and the UI says "Wrong user name or password" although the password is
 * right (and was already sent in clear text on the first hop). The user has no way to find out that the URL is the
 * problem.
 *
 * <p>Expected: a 401/403 from a different origin than the configured one is reported as a redirect problem that
 * names the final origin ("redirected to https://mail.example.org/…, credentials are not forwarded; use that URL"),
 * not as wrong credentials.
 */
class M9SchemeUpgradeRedirectAdversaryTest {

    /** 301 to https for the first request, then 401 for any request without Authorization. */
    static final class MailcowLikeTransport implements OutboundTransport {

        final List<OutboundRequest> requests = new ArrayList<>();

        @Override
        public synchronized OutboundResponse exchange(OutboundRequest request, long deadlineNanos) {
            requests.add(request);
            if ("http".equals(request.uri().getScheme())) {
                URI https = URI.create("https" + request.uri().toString().substring(4));
                return new OutboundResponse(301, request.uri(), Map.of("Location", List.of(https.toString())),
                        new byte[0]);
            }
            if (request.header("Authorization") == null) {
                return new OutboundResponse(401, request.uri(),
                        Map.of("WWW-Authenticate", List.of("Basic realm=\"SOGo\"")), new byte[0]);
            }
            return new OutboundResponse(207, request.uri(), Map.of("Content-Type", List.of("application/xml")),
                    "<d:multistatus xmlns:d=\"DAV:\"/>".getBytes());
        }

        @Override
        public void close() {
        }
    }

    @Test
    void aSchemeUpgradeRedirectIsNotReportedAsWrongCredentials() {
        MailcowLikeTransport transport = new MailcowLikeTransport();
        FakeResolver dns = new FakeResolver().answer("mail.example.org", "203.0.113.25");
        OutboundCalendarHttp http = new OutboundCalendarHttp(
                new OutboundHttpClient(new UrlGuard(UrlGuardPolicy.DEFAULT, dns), transport));
        CalDavClient client = new CalDavClient(http, Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC));

        CalendarFetchException failure = catchThrowableOfType(CalendarFetchException.class,
                () -> client.query(URI.create("http://mail.example.org/SOGo/dav/max/Calendar/personal/"),
                        new Credentials("max", "correct-app-password"), Instant.parse("2026-12-01T00:00:00Z"),
                        Instant.parse("2027-02-01T00:00:00Z")));

        assertThat(transport.requests).hasSize(2);
        assertThat(transport.requests.get(1).header("Authorization")).as("dropped on the new origin").isNull();
        assertThat(failure).isNotNull();
        assertThat(failure.failure())
                .as("the password is right; the problem is the redirect to another origin")
                .isNotEqualTo(CalendarFetchException.Failure.UNAUTHORIZED);
    }
}
