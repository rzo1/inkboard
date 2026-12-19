package dev.inkboard.transit.http;

import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link GuardedTransitHttpClient} against a tiny raw HTTP/1.1 server on an ephemeral loopback port
 * (no fixed port, no external network). Each server answers every accepted connection with one canned response.
 */
@Timeout(30)
class LoopbackHttpTest {

    private final CountDownLatch release = new CountDownLatch(1);
    private ServerSocket server;
    private Thread acceptor;
    private final AtomicInteger connections = new AtomicInteger();

    /** Starts the server; {@code head} + {@code body} are written, then the connection stalls if {@code stall}. */
    private URI serve(byte[] head, byte[] body, boolean stall) throws IOException {
        server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        acceptor = Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    connections.incrementAndGet();
                    Thread.ofVirtual().start(() -> handle(s, head, body, stall));
                } catch (IOException e) {
                    return;
                }
            }
        });
        return URI.create("http://127.0.0.1:" + server.getLocalPort() + "/nvbw/XML_DM_REQUEST?x=1");
    }

    private void handle(Socket s, byte[] head, byte[] body, boolean stall) {
        try (s) {
            readRequestHead(s.getInputStream());
            OutputStream out = s.getOutputStream();
            if (head != null) {
                out.write(head);
            }
            if (body != null) {
                out.write(body);
            }
            out.flush();
            if (stall) {
                release.await(20, TimeUnit.SECONDS);
            }
        } catch (Exception ignored) {
            // client went away
        }
    }

    private static void readRequestHead(InputStream in) throws IOException {
        int state = 0;
        int b;
        while ((b = in.read()) != -1) {
            state = switch (state) {
                case 0, 2 -> b == '\r' ? state + 1 : 0;
                case 1, 3 -> b == '\n' ? state + 1 : 0;
                default -> 0;
            };
            if (state == 4) {
                return;
            }
        }
    }

    @AfterEach
    void stop() throws Exception {
        release.countDown();
        if (server != null) {
            server.close();
        }
        if (acceptor != null) {
            acceptor.join(5000);
        }
    }

    private static GuardedTransitHttpClient client(Duration overall, long maxBytes) {
        return TestHttpClients.loopback(Duration.ofSeconds(2), overall, maxBytes);
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    @Test
    void plainResponse() throws Exception {
        byte[] body = "{\"stopEvents\":[]}".getBytes(StandardCharsets.UTF_8);
        URI uri = serve(ascii("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n"), body, false);
        try (GuardedTransitHttpClient c = client(Duration.ofSeconds(5), 1024)) {
            HttpResponseData r = c.send(HttpRequestData.get(uri, Map.of("Accept", "application/json")));
            assertThat(r.status()).isEqualTo(200);
            assertThat(r.contentType()).isEqualTo("application/json");
            assertThat(r.bodyAsString()).isEqualTo("{\"stopEvents\":[]}");
        }
    }

    @Test
    void gzipResponseIsDecoded() throws Exception {
        byte[] json = "{\"ok\":\"Tübingen\"}".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(gz)) {
            z.write(json);
        }
        byte[] body = gz.toByteArray();
        URI uri = serve(ascii("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Encoding: gzip\r\n"
                + "Content-Length: " + body.length + "\r\nConnection: close\r\n\r\n"), body, false);
        try (GuardedTransitHttpClient c = client(Duration.ofSeconds(5), 1024)) {
            assertThat(c.send(HttpRequestData.get(uri, Map.of())).bodyAsString()).isEqualTo("{\"ok\":\"Tübingen\"}");
        }
    }

    @Test
    void redirectIsNotFollowed() throws Exception {
        URI uri = serve(ascii("HTTP/1.1 302 Found\r\nLocation: http://169.254.169.254/latest/meta-data\r\n"
                + "Content-Length: 0\r\nConnection: close\r\n\r\n"), null, false);
        try (GuardedTransitHttpClient c = client(Duration.ofSeconds(5), 1024)) {
            HttpResponseData r = c.send(HttpRequestData.get(uri, Map.of()));
            assertThat(r.status()).isEqualTo(302);
            assertThat(r.isSuccess()).isFalse();
        }
        assertThat(connections).hasValue(1);
    }

    @Test
    void noHeadersAtAllTimesOut() throws Exception {
        URI uri = serve(null, null, true);
        try (GuardedTransitHttpClient c = client(Duration.ofMillis(800), 1024)) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> c.send(HttpRequestData.get(uri, Map.of())))
                    .isInstanceOfSatisfying(TransitProviderException.class, e -> {
                        assertThat(e.kind()).isEqualTo(Kind.NETWORK);
                        assertThat(e.getMessage()).contains("timeout").doesNotContain("x=1");
                    });
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Test
    void tricklingBodyIsCutOffByTheOverallDeadline() throws Exception {
        URI uri = serve(ascii("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 100\r\n\r\n"),
                ascii("{\"a\":"), true);
        try (GuardedTransitHttpClient c = client(Duration.ofMillis(800), 1024)) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> c.send(HttpRequestData.get(uri, Map.of())))
                    .isInstanceOfSatisfying(TransitProviderException.class,
                            e -> assertThat(e.kind()).isEqualTo(Kind.NETWORK));
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Test
    void declaredTooLargeBodyIsRejected() throws Exception {
        URI uri = serve(ascii("HTTP/1.1 200 OK\r\nContent-Length: 5000\r\nConnection: close\r\n\r\n"),
                new byte[5000], false);
        try (GuardedTransitHttpClient c = client(Duration.ofSeconds(5), 1000)) {
            assertThatThrownBy(() -> c.send(HttpRequestData.get(uri, Map.of())))
                    .isInstanceOfSatisfying(TransitProviderException.class,
                            e -> assertThat(e.kind()).isEqualTo(Kind.TOO_LARGE));
        }
    }

    @Test
    void undeclaredTooLargeBodyIsCutWhileReceiving() throws Exception {
        // no Content-Length: body until the connection closes
        URI uri = serve(ascii("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n"), new byte[50_000], false);
        try (GuardedTransitHttpClient c = client(Duration.ofSeconds(5), 1000)) {
            assertThatThrownBy(() -> c.send(HttpRequestData.get(uri, Map.of())))
                    .isInstanceOfSatisfying(TransitProviderException.class,
                            e -> assertThat(e.kind()).isEqualTo(Kind.TOO_LARGE));
        }
    }

    @Test
    void aHangingDnsLookupOfTheGuardEndsWithinTheOneDeadline() {
        // the guard resolves the host; a DNS server that does not answer must not extend the 1 s deadline
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        HostResolver slowResolver = host -> {
            try {
                release.await(30, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return java.util.List.of(InetAddress.getLoopbackAddress());
        };
        try (GuardedTransitHttpClient c = TestHttpClients.withGuard(
                new UrlGuard(UrlGuardPolicy.DEFAULT.withLoopback(true), slowResolver), Duration.ofSeconds(2),
                Duration.ofSeconds(1), 1000)) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> c.send(HttpRequestData.get(URI.create("http://dns-hangs.example/"), Map.of())))
                    .isInstanceOfSatisfying(TransitProviderException.class, e -> {
                        assertThat(e.kind()).isEqualTo(Kind.NETWORK);
                        assertThat(e.getMessage()).contains("timeout");
                    });
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        } finally {
            release.countDown();
        }
    }

    @Test
    void aRefusalOfTheGuardIsPassedOnUnchanged() {
        try (GuardedTransitHttpClient c = TestHttpClients.withGuard(
                new UrlGuard(UrlGuardPolicy.PUBLIC_ONLY, TestHttpClients.LITERALS_ONLY), Duration.ofSeconds(2),
                Duration.ofSeconds(1), 1000)) {
            assertThatThrownBy(() -> c.send(HttpRequestData.get(URI.create("http://10.0.0.1/"), Map.of())))
                    .isInstanceOfSatisfying(TransitProviderException.class,
                            e -> assertThat(e.kind()).isEqualTo(Kind.URL_REJECTED));
        }
    }

    @Test
    void connectionRefusedIsANetworkError() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = s.getLocalPort();
        }
        try (GuardedTransitHttpClient c = client(Duration.ofSeconds(5), 1000)) {
            assertThatThrownBy(() -> c.send(HttpRequestData.get(URI.create("http://127.0.0.1:" + port + "/"),
                    Map.of())))
                    .isInstanceOfSatisfying(TransitProviderException.class,
                            e -> assertThat(e.kind()).isEqualTo(Kind.NETWORK));
        }
    }
}
