package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.http.LoopbackFetchers;
import dev.inkboard.weather.http.OutboundHttpFetcher;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M3 pre-work (MAJOR, fails by default).
 *
 * <p>{@code JdkHttpFetcher} (since M9 {@link OutboundHttpFetcher} on the shared SPI client) uses {@code HttpRequest.timeout(...)} with {@code BodyHandlers.ofInputStream()}.
 * That timeout only covers the arrival of the response headers; the body is then read through
 * {@code LimitedInputStream.readAll} without any deadline. A peer (or a broken middlebox / NAT on the NAS)
 * that sends the headers and then stops sending keeps the calling thread blocked forever. In
 * {@code ForecastCache} that thread holds the station's monitor, so every later {@code refreshIfDue},
 * {@code refresh} and {@code snapshot} of that station blocks as well: the forecast never refreshes again
 * and rendering hangs.
 *
 * <p>Uses a loopback socket on an ephemeral port (no fixed port, no external network).
 */
class HttpBodyStallTest {

    @Test
    void stalledResponseBodyIsAbortedByATimeout() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "adversary-stall");
            t.setDaemon(true);
            return t;
        });
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                OutboundHttpFetcher fetcher = LoopbackFetchers.create(Duration.ofSeconds(1), Duration.ofSeconds(1), 1 << 20)) {
            pool.submit(() -> {
                try (Socket s = server.accept()) {
                    InputStream in = s.getInputStream();
                    // read the request head
                    int last4 = 0;
                    int b;
                    while ((b = in.read()) >= 0) {
                        last4 = (last4 << 8) | b;
                        if (last4 == 0x0D0A0D0A) {
                            break;
                        }
                    }
                    OutputStream out = s.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n"
                            + "Content-Length: 100000\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(new byte[16]);
                    out.flush();
                    done.await(60, TimeUnit.SECONDS); // stall: never send the rest
                } catch (IOException | InterruptedException e) {
                    // test ends
                }
                return null;
            });

            URI uri = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/MOSMIX_L_LATEST_Q246.kmz");
            Future<Object> call = pool.submit(() -> {
                try {
                    return fetcher.fetch(uri, CacheValidators.NONE);
                } catch (FetchException e) {
                    return e;
                }
            });
            Object outcome;
            try {
                outcome = call.get(10, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                outcome = null;
                call.cancel(true);
            }
            assertThat(outcome)
                    .as("fetch() with a 1 s request timeout must give up on a stalled body within 10 s")
                    .isInstanceOf(FetchException.class);
        } finally {
            done.countDown();
            pool.shutdownNow();
        }
    }
}
