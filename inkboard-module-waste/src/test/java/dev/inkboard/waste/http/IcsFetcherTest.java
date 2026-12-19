package dev.inkboard.waste.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.net.http.JdkOutboundTransport;
import dev.inkboard.spi.net.http.OutboundHttpClient;
import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.net.http.OutboundTransport;
import dev.inkboard.waste.testsupport.Fixtures;
import dev.inkboard.waste.testsupport.ScriptedWasteHttp;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class IcsFetcherTest {

    private static final URI FEED = URI.create("https://abfall.example/ical/strasse-7.ics?token=secret123");
    private static final Map<String, List<String>> ICS = Map.of("Content-Type", List.of("text/calendar"));

    /** IP literals only; names resolve as configured. */
    private static HostResolver resolver(String name, String address) {
        return host -> {
            if (host.equalsIgnoreCase(name)) {
                return List.of(InetAddress.ofLiteral(address));
            }
            try {
                return List.of(InetAddress.ofLiteral(host));
            } catch (IllegalArgumentException e) {
                throw new UnknownHostException(host);
            }
        };
    }

    @Test
    void aFeedIsFetchedWithValidatorsAndBasicAuth() throws Exception {
        ScriptedWasteHttp http = new ScriptedWasteHttp().then(200,
                Map.of("Content-Type", List.of("text/calendar"), "ETag", List.of("\"v2\"")),
                Fixtures.text("musterstadt.ics"));
        IcsFetcher.Result result = new IcsFetcher(http).fetch(FEED, new Credentials("anna", "pässwort"), "\"v1\"",
                "Mon, 01 Dec 2026 08:00:00 GMT");
        assertThat(result).isInstanceOfSatisfying(IcsFetcher.Modified.class, modified -> {
            assertThat(modified.etag()).isEqualTo("\"v2\"");
            assertThat(modified.text()).contains("Restmüll");
        });
        var request = http.requests().getFirst();
        assertThat(request.header("If-None-Match")).isEqualTo("\"v1\"");
        assertThat(request.header("If-Modified-Since")).isEqualTo("Mon, 01 Dec 2026 08:00:00 GMT");
        assertThat(request.header("Authorization")).isEqualTo("Basic "
                + Base64.getEncoder().encodeToString("anna:pässwort".getBytes(StandardCharsets.UTF_8)));
        assertThat(request.maxBodyBytes()).isEqualTo(IcsFetcher.MAX_BODY_BYTES);
        assertThat(request.timeout()).isEqualTo(IcsFetcher.TIMEOUT);
    }

    @Test
    void notModifiedKeepsTheValidators() throws Exception {
        ScriptedWasteHttp http = new ScriptedWasteHttp().then(304, Map.of(), "");
        assertThat(new IcsFetcher(http).fetch(FEED, null, "\"v1\"", null))
                .isEqualTo(new IcsFetcher.NotModified("\"v1\"", null));
    }

    @Test
    void httpErrorsAreMappedAndTheUrlSecretStaysOutOfTheMessage() {
        Map<Integer, FetchFailure> cases = Map.of(401, FetchFailure.UNAUTHORIZED, 403, FetchFailure.FORBIDDEN,
                404, FetchFailure.NOT_FOUND, 410, FetchFailure.NOT_FOUND, 500, FetchFailure.HTTP_STATUS);
        cases.forEach((status, failure) -> {
            ScriptedWasteHttp http = new ScriptedWasteHttp().then(status, Map.of(), "nope");
            assertThatThrownBy(() -> new IcsFetcher(http).fetch(FEED, null, null, null))
                    .isInstanceOfSatisfying(WasteFetchException.class, e -> {
                        assertThat(e.failure()).isEqualTo(failure);
                        assertThat(e.status()).isEqualTo(status);
                        assertThat(e.getMessage()).doesNotContain("secret123", "strasse-7");
                    });
        });
    }

    @Test
    void anHtmlPageIsNoFeed() {
        ScriptedWasteHttp http = new ScriptedWasteHttp().then(200, Map.of("Content-Type", List.of("text/html")),
                Fixtures.text("not-ical.html"));
        assertThatThrownBy(() -> new IcsFetcher(http).fetch(FEED, null, null, null))
                .isInstanceOfSatisfying(WasteFetchException.class,
                        e -> assertThat(e.failure()).isEqualTo(FetchFailure.INVALID_RESPONSE));
    }

    @Test
    void aWindows1252FeedIsDecoded() throws Exception {
        byte[] body = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nSUMMARY:Restm\u00fcll\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
                .getBytes(java.nio.charset.Charset.forName("windows-1252"));
        ScriptedWasteHttp http = new ScriptedWasteHttp().then(request ->
                new dev.inkboard.spi.net.http.OutboundResponse(200, request.uri(), ICS, body));
        assertThat(((IcsFetcher.Modified) new IcsFetcher(http).fetch(FEED, null, null, null)).text())
                .contains("Restmüll");
    }

    @Test
    void aHostInTheLanIsBlockedBeforeAnyConnection() {
        AtomicInteger exchanges = new AtomicInteger();
        OutboundTransport transport = new OutboundTransport() {
            @Override
            public dev.inkboard.spi.net.http.OutboundResponse exchange(
                    dev.inkboard.spi.net.http.OutboundRequest request, long deadlineNanos) {
                exchanges.incrementAndGet();
                throw new AssertionError("must not connect");
            }

            @Override
            public void close() {
            }
        };
        UrlGuard guard = new UrlGuard(UrlGuardPolicy.DEFAULT, resolver("abfall.example", "169.254.169.254"));
        try (OutboundWasteHttp http = new OutboundWasteHttp(new OutboundHttpClient(guard, transport))) {
            assertThatThrownBy(() -> new IcsFetcher(http).fetch(FEED, null, null, null))
                    .isInstanceOfSatisfying(WasteFetchException.class,
                            e -> assertThat(e.failure()).isEqualTo(FetchFailure.BLOCKED_URL));
        }
        assertThat(exchanges).hasValue(0);
    }

    /** One deadline over the whole exchange: a peer that stalls after the headers ends in a timeout. */
    @Test
    void aBodyThatStallsAfterTheHeadersTimesOut() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread peer = Thread.ofVirtual().start(() -> {
                try (Socket socket = server.accept()) {
                    InputStream in = socket.getInputStream();
                    in.read(new byte[8192]);
                    OutputStream out = socket.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/calendar\r\nContent-Length: 100000\r\n\r\n"
                            + "BEGIN:VCALENDAR\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    done.await(30, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // test peer
                }
            });
            UrlGuard guard = new UrlGuard(UrlGuardPolicy.DEFAULT.withLoopback(true), resolver("-", "127.0.0.1"));
            URI uri = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/abfall.ics");
            try (OutboundWasteHttp http = new OutboundWasteHttp(new OutboundHttpClient(guard,
                    new JdkOutboundTransport(Duration.ofSeconds(1))))) {
                long start = System.nanoTime();
                assertTimeoutPreemptively(Duration.ofSeconds(10), () ->
                        assertThatThrownBy(() -> new IcsFetcher(http, Duration.ofSeconds(1)).fetch(uri, null, null,
                                null)).isInstanceOfSatisfying(WasteFetchException.class,
                                        e -> assertThat(e.failure()).isEqualTo(FetchFailure.TIMEOUT)));
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
            } finally {
                done.countDown();
                peer.join(5000);
            }
        }
    }

    @Test
    void transportFailuresAreTranslated() {
        assertThat(IcsFetcher.translate(new OutboundHttpException(OutboundHttpException.Kind.TOO_LARGE, "x"))
                .failure()).isEqualTo(FetchFailure.TOO_LARGE);
        assertThat(IcsFetcher.translate(new OutboundHttpException(OutboundHttpException.Kind.REDIRECT, "x"))
                .failure()).isEqualTo(FetchFailure.REDIRECT);
    }
}
