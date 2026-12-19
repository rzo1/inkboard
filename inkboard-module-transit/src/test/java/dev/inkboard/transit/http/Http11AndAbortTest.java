package dev.inkboard.transit.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.net.OutboundHttp;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.efa.EfaConfig;
import dev.inkboard.transit.provider.efa.EfaProvider;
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
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * M5: the client speaks plain HTTP/1.1 (no cleartext HTTP/2 upgrade, so a cut body is a size error and not an HTTP/2 "stream
 * cancelled"), non-200 statuses surface as "HTTP <code>", and {@link GuardedTransitHttpClient#close()} aborts a running
 * exchange at once (shutdown must not wait for a stalled provider).
 */
class Http11AndAbortTest {

    private final ServerSocket server;
    private final CopyOnWriteArrayList<String> heads = new CopyOnWriteArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);

    Http11AndAbortTest() throws IOException {
        server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
    }

    @AfterEach
    void stop() throws IOException {
        release.countDown();
        server.close();
    }

    private void serve(Consumer<OutputStream> answer) {
        Thread.ofVirtual().start(() -> {
            try (Socket socket = server.accept()) {
                heads.add(readHead(socket.getInputStream()));
                OutputStream out = socket.getOutputStream();
                answer.accept(out);
                out.flush();
                release.await(20, TimeUnit.SECONDS);
            } catch (IOException | InterruptedException e) {
                // test server gone
            }
        });
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int matched = 0;
        while (matched < 4) {
            int b = in.read();
            if (b < 0) {
                break;
            }
            head.write(b);
            matched = (b == '\r' || b == '\n') ? matched + 1 : 0;
        }
        return head.toString(StandardCharsets.ISO_8859_1);
    }

    private static void write(OutputStream out, String text) {
        try {
            out.write(text.getBytes(StandardCharsets.ISO_8859_1));
        } catch (IOException e) {
            // client went away
        }
    }

    private URI uri() {
        return URI.create("http://127.0.0.1:" + server.getLocalPort() + "/nvbw/XML_DM_REQUEST");
    }

    private static GuardedTransitHttpClient client(long maxBytes) {
        return TestHttpClients.loopback(Duration.ofSeconds(2), Duration.ofSeconds(5), maxBytes);
    }

    @Test
    void requestsAreHttp11WithoutUpgradeAndOversizeIsASizeError() {
        serve(out -> {
            write(out, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n");
            String chunk = "x".repeat(4096);
            for (int i = 0; i < 64; i++) {
                write(out, Integer.toHexString(chunk.length()) + "\r\n" + chunk + "\r\n");
            }
        });
        try (GuardedTransitHttpClient client = client(16 * 1024)) {
            assertThatThrownBy(() -> client.send(HttpRequestData.get(uri(), Map.of())))
                    .isInstanceOfSatisfying(TransitProviderException.class, e -> {
                        assertThat(e.kind()).isEqualTo(TransitProviderException.Kind.TOO_LARGE);
                        assertThat(e.getMessage()).doesNotContainIgnoringCase("stream").doesNotContain("cancel");
                    });
        }
        String head = heads.getFirst();
        assertThat(head).startsWith("GET /nvbw/XML_DM_REQUEST HTTP/1.1\r\n");
        assertThat(head.toLowerCase()).doesNotContain("upgrade:").doesNotContain("http2-settings")
                .contains("user-agent: " + OutboundHttp.USER_AGENT.toLowerCase());
    }

    @Test
    void aNonOkStatusSurfacesAsHttpCode() {
        serve(out -> write(out, "HTTP/1.1 503 Service Unavailable\r\nContent-Type: text/html\r\n"
                + "Content-Length: 22\r\nConnection: close\r\n\r\n<h1>maintenance</h1>\r\n"));
        try (GuardedTransitHttpClient client = client(GuardedTransitHttpClient.DEFAULT_MAX_BODY_BYTES)) {
            EfaProvider provider = new EfaProvider(new EfaConfig("efa", URI.create("http://127.0.0.1:"
                    + server.getLocalPort() + "/nvbw"), null, null, null, EfaConfig.DEFAULT_REQUEST_LIMIT, null), client);
            assertThatThrownBy(() -> provider.departures("de:08125:1438", Instant.now(), 10, null))
                    .isInstanceOfSatisfying(TransitProviderException.class, e -> {
                        assertThat(e.kind()).isEqualTo(TransitProviderException.Kind.HTTP_STATUS);
                        assertThat(e.getMessage()).contains("HTTP 503").doesNotContain("maintenance");
                    });
        }
    }

    @Test
    void closeAbortsAStalledExchangeWithoutWaitingForTheDeadline() throws Exception {
        serve(out -> write(out, "HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\n{\"partial\":"));
        GuardedTransitHttpClient client = client(GuardedTransitHttpClient.DEFAULT_MAX_BODY_BYTES);
        CompletableFuture<Throwable> outcome = CompletableFuture.supplyAsync(() -> {
            try {
                client.send(HttpRequestData.get(uri(), Map.of()));
                return null;
            } catch (RuntimeException e) {
                return e;
            }
        });
        long waitedFor = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (heads.isEmpty() && System.nanoTime() < waitedFor) {
            Thread.sleep(10);
        }
        Thread.sleep(100);
        long start = System.nanoTime();
        client.close();
        Throwable failure = outcome.get(3, TimeUnit.SECONDS);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).as("abort, not the 5 s deadline")
                .isLessThan(Duration.ofSeconds(2));
        assertThat(failure).isInstanceOf(TransitProviderException.class);
        // an expected end at shutdown: no cause, so the provider wrapper logs one INFO line without a stack trace
        assertThat(failure).hasMessageContaining("aborted: server stopping").hasNoCause();
    }
}
