package dev.inkboard.weather.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.net.OutboundHttp;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.spi.net.http.OutboundResponse;
import dev.inkboard.weather.forecast.WeatherFailure;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Request building and response handling of the weather fetcher without network, plus a short loopback check. */
class OutboundHttpFetcherTest {

    private static final URI URI_ = URI.create("https://opendata.dwd.de/x.kmz");

    private static OutboundResponse response(int status, Map<String, List<String>> headers, String body) {
        return new OutboundResponse(status, URI_, headers, body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void unconditionalRequestHasTheLimitsButNoValidators() {
        try (OutboundHttpFetcher fetcher = LoopbackFetchers.create(Duration.ofSeconds(1), Duration.ofSeconds(7), 100)) {
            OutboundRequest request = fetcher.request(URI_, CacheValidators.NONE);

            assertThat(request.method()).isEqualTo("GET");
            assertThat(request.timeout()).isEqualTo(Duration.ofSeconds(7));
            assertThat(request.maxBodyBytes()).isEqualTo(100);
            assertThat(request.maxRedirects()).isEqualTo(OutboundRequest.MAX_REDIRECTS);
            assertThat(request.header("If-None-Match")).isNull();
            assertThat(request.header("If-Modified-Since")).isNull();
        }
    }

    @Test
    void conditionalRequestSendsBothValidatorsVerbatim() {
        CacheValidators v = new CacheValidators("\"6b1535a8-4697\"", "Sun, 06 Dec 2026 10:15:04 GMT");
        try (OutboundHttpFetcher fetcher = LoopbackFetchers.create()) {
            OutboundRequest request = fetcher.request(URI_, v);

            assertThat(request.header("If-None-Match")).isEqualTo("\"6b1535a8-4697\"");
            assertThat(request.header("If-Modified-Since")).isEqualTo("Sun, 06 Dec 2026 10:15:04 GMT");
        }
    }

    @Test
    void onlyAbsoluteHttpUrisAreFetched() {
        try (OutboundHttpFetcher fetcher = LoopbackFetchers.create()) {
            for (String bad : List.of("file:///etc/passwd", "ftp://host/x", "/relative", "jar:file:/x.jar!/a")) {
                assertThatThrownBy(() -> fetcher.fetch(URI.create(bad), null)).as(bad)
                        .isInstanceOfSatisfying(FetchException.class, e -> assertThat(e.statusCode()).isEqualTo(-1));
            }
        }
    }

    @Test
    void okReturnsBodyAndNewValidators() throws FetchException {
        FetchResult result = OutboundHttpFetcher.toResult(URI_, response(200, Map.of("ETag", List.of("\"abc\""),
                "Last-Modified", List.of("Sun, 06 Dec 2026 10:15:04 GMT")), "hello"), CacheValidators.NONE);

        assertThat(result).isInstanceOf(FetchResult.Body.class);
        assertThat(((FetchResult.Body) result).content()).asString().isEqualTo("hello");
        assertThat(result.validators()).isEqualTo(new CacheValidators("\"abc\"", "Sun, 06 Dec 2026 10:15:04 GMT"));
    }

    @Test
    void notModifiedKeepsTheOldValidatorsUnlessNewOnesAreSent() throws FetchException {
        CacheValidators old = new CacheValidators("\"abc\"", "Sun, 06 Dec 2026 10:15:04 GMT");

        FetchResult same = OutboundHttpFetcher.toResult(URI_, response(304, Map.of(), ""), old);
        assertThat(same).isEqualTo(new FetchResult.NotModified(old));

        FetchResult updated = OutboundHttpFetcher.toResult(URI_, response(304, Map.of("ETag", List.of("\"def\"")), ""),
                old);
        assertThat(updated.validators()).isEqualTo(new CacheValidators("\"def\"", old.lastModified()));
    }

    @Test
    void notModifiedWithoutValidatorsIsAnError() {
        assertThatThrownBy(() -> OutboundHttpFetcher.toResult(URI_, response(304, Map.of(), ""), CacheValidators.NONE))
                .isInstanceOf(FetchException.class);
    }

    @Test
    void otherStatusCodesFailWithTheCode() {
        for (int status : new int[] {204, 301, 404, 500, 503}) {
            assertThatThrownBy(() -> OutboundHttpFetcher.toResult(URI_, response(status, Map.of(), "x"), null))
                    .isInstanceOfSatisfying(FetchException.class, e -> assertThat(e.statusCode()).isEqualTo(status));
        }
    }

    @Test
    void constructorValidatesAndCloses() {
        assertThatThrownBy(() -> LoopbackFetchers.create(Duration.ofSeconds(1), Duration.ZERO, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LoopbackFetchers.create(Duration.ofSeconds(1), Duration.ofSeconds(1), 0))
                .isInstanceOf(IllegalArgumentException.class);
        try (OutboundHttpFetcher fetcher = LoopbackFetchers.create()) {
            assertThat(fetcher.maxBodyBytes()).isEqualTo(OutboundHttpFetcher.DEFAULT_MAX_BODY_BYTES);
        }
    }

    @Test
    void cacheValidatorsNormalizeBlanks() {
        assertThat(new CacheValidators(" ", "")).isEqualTo(CacheValidators.NONE);
        assertThat(CacheValidators.NONE.isEmpty()).isTrue();
        assertThat(new CacheValidators("\"x\"", null).isEmpty()).isFalse();
    }

    @Test
    void bodyIsDefensivelyCopied() {
        byte[] data = {1, 2, 3};
        FetchResult.Body body = new FetchResult.Body(data, null);
        data[0] = 9;
        body.content()[1] = 9;
        assertThat(body.content()).containsExactly(1, 2, 3);
        assertThat(body.validators()).isEqualTo(CacheValidators.NONE);
    }

    /** Over a socket: the conditional headers and the neutral User-Agent arrive, failures keep their category. */
    @Test
    void overALoopbackSocketValidatorsAndUserAgentArriveAndFailuresKeepTheirCategory() throws Exception {
        StringBuilder head = new StringBuilder();
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread peer = Thread.ofVirtual().start(() -> {
                for (int i = 0; i < 3; i++) {
                    try (Socket s = server.accept()) {
                        InputStream in = s.getInputStream();
                        int last4 = 0;
                        int b;
                        StringBuilder current = new StringBuilder();
                        while ((b = in.read()) >= 0) {
                            current.append((char) b);
                            last4 = (last4 << 8) | b;
                            if (last4 == 0x0D0A0D0A) {
                                break;
                            }
                        }
                        OutputStream out = s.getOutputStream();
                        if (i == 0) {
                            head.append(current);
                            out.write("HTTP/1.1 304 Not Modified\r\nConnection: close\r\n\r\n"
                                    .getBytes(StandardCharsets.US_ASCII));
                        } else if (i == 1) {
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\nConnection: close\r\n\r\n"
                                    .getBytes(StandardCharsets.US_ASCII));
                        } else {
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: 10\r\nConnection: close\r\n\r\n"
                                    .getBytes(StandardCharsets.US_ASCII));
                            Thread.sleep(3000);
                        }
                        out.flush();
                    } catch (IOException | InterruptedException e) {
                        return;
                    }
                }
            });
            URI uri = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/Q246/kml/MOSMIX_L_LATEST_Q246.kmz");
            try (OutboundHttpFetcher fetcher = LoopbackFetchers.create(Duration.ofSeconds(1), Duration.ofMillis(800),
                    100)) {
                assertThat(fetcher.fetch(uri, new CacheValidators("\"q\"", "Sun, 06 Dec 2026 10:15:04 GMT")))
                        .isInstanceOf(FetchResult.NotModified.class);
                assertThat(head.toString()).contains("If-None-Match: \"q\"")
                        .contains("If-Modified-Since: Sun, 06 Dec 2026 10:15:04 GMT")
                        .contains("User-Agent: " + OutboundHttp.USER_AGENT);

                FetchException tooLarge = org.assertj.core.api.Assertions.catchThrowableOfType(FetchException.class,
                        () -> fetcher.fetch(uri, CacheValidators.NONE));
                assertThat(WeatherFailure.of(tooLarge)).isEqualTo(WeatherFailure.TOO_LARGE);
                assertThat(tooLarge).hasMessageContaining("1000");

                FetchException timeout = org.assertj.core.api.Assertions.catchThrowableOfType(FetchException.class,
                        () -> fetcher.fetch(uri, CacheValidators.NONE));
                assertThat(WeatherFailure.of(timeout)).isEqualTo(WeatherFailure.TIMEOUT);
                assertThat(timeout.statusCode()).isEqualTo(-1);
            }
            peer.join(5000);
        }
    }
}
