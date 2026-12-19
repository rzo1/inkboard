package dev.inkboard.transit.adversary;

import dev.inkboard.transit.http.HttpRequestData;
import dev.inkboard.transit.http.GuardedTransitHttpClient;
import dev.inkboard.transit.http.TestHttpClients;
import dev.inkboard.transit.provider.TransitProviderException;
import org.junit.jupiter.api.Test;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * ADVERSARY [MAJOR]: the request timeout of {@code JdkTransitHttpClient} (since M9 {@link GuardedTransitHttpClient} on the shared SPI client) only covers the time until the response
 * headers arrive. The body is read from {@code BodyHandlers.ofInputStream()} without any timeout, so a server that
 * sends headers and then stalls (or trickles) blocks the calling thread forever. In {@code DepartureCache} that is
 * the render thread, and every single-flight waiter joins the same future without a timeout.
 *
 * <p>Expected: a {@code TransitProviderException(NETWORK)} after about the request timeout (1 s here).
 * Uses an ephemeral loopback port, no fixed port, no external network.
 */
class HttpBodyStallAdversaryTest {

    @Test
    void stalledBodyMustTimeOut() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread t = Thread.ofVirtual().start(() -> {
                try (Socket s = server.accept()) {
                    InputStream in = s.getInputStream();
                    byte[] buf = new byte[4096];
                    in.read(buf); // request head (small enough for one read)
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 1000\r\n\r\n{")
                            .getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    done.await(30, TimeUnit.SECONDS); // stall: headers sent, body never completes
                } catch (Exception ignored) {
                    // test server
                }
            });
            URI uri = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/nvbw/XML_DM_REQUEST");
            try (GuardedTransitHttpClient client = TestHttpClients.loopback(Duration.ofSeconds(1), Duration.ofSeconds(1),
                    GuardedTransitHttpClient.DEFAULT_MAX_BODY_BYTES)) {
                long start = System.nanoTime();
                assertTimeoutPreemptively(Duration.ofSeconds(8), () ->
                        assertThatThrownBy(() -> client.send(HttpRequestData.get(uri, Map.of())))
                                .isInstanceOf(TransitProviderException.class),
                        "send() must give up after the 1 s request timeout even if the body stalls");
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
            } finally {
                done.countDown();
                t.join(5000);
            }
        }
    }
}
