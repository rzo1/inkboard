package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.http.LoopbackFetchers;
import dev.inkboard.weather.http.OutboundHttpFetcher;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M3 pre-work round 2: probes of the new {@code sendAsync} + deadline implementation of
 * {@code JdkHttpFetcher} (since M9 {@link OutboundHttpFetcher} on the shared SPI client) against loopback sockets on ephemeral ports. These are regression guards (they pass
 * against the round-2 code); they pin down that the deadline really frees threads and connections.
 */
class HttpRound2ProbeTest {

    /** Minimal loopback server: each accepted connection is handed to {@code handler} on a daemon thread. */
    private static final class Server implements AutoCloseable {
        final ServerSocket socket;
        final ExecutorService pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "adversary-r2-server");
            t.setDaemon(true);
            return t;
        });

        Server(Consumer<Socket> handler) throws IOException {
            socket = new ServerSocket(0, 512, InetAddress.getLoopbackAddress());
            pool.submit(() -> {
                while (!socket.isClosed()) {
                    try {
                        Socket s = socket.accept();
                        pool.submit(() -> handler.accept(s));
                    } catch (IOException e) {
                        return;
                    }
                }
            });
        }

        URI uri() {
            return URI.create("http://127.0.0.1:" + socket.getLocalPort() + "/MOSMIX_L_LATEST_Q246.kmz");
        }

        @Override
        public void close() throws IOException {
            socket.close();
            pool.shutdownNow();
        }
    }

    private static void readRequestHead(InputStream in) throws IOException {
        int last4 = 0;
        int b;
        while ((b = in.read()) >= 0) {
            last4 = (last4 << 8) | b;
            if (last4 == 0x0D0A0D0A) {
                return;
            }
        }
    }

    /**
     * 200 requests whose body stalls after the headers. Every one must end with a timeout, the client must
     * close each connection (the server sees EOF/reset), and the JVM must not accumulate threads.
     */
    @Test
    void twoHundredStalledBodiesLeakNeitherThreadsNorConnections() throws Exception {
        AtomicInteger closedByClient = new AtomicInteger();
        try (Server server = new Server(s -> {
            try (s) {
                InputStream in = s.getInputStream();
                readRequestHead(in);
                OutputStream out = s.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\nContent-Length: 100000\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                out.write(new byte[16]);
                out.flush();
                s.setSoTimeout(10_000);
                try {
                    if (in.read() < 0) {
                        closedByClient.incrementAndGet();
                    }
                } catch (SocketTimeoutException e) {
                    // connection kept open by the client: not counted
                } catch (IOException e) {
                    closedByClient.incrementAndGet(); // reset
                }
            } catch (IOException e) {
                // ignore
            }
        }); OutboundHttpFetcher fetcher = LoopbackFetchers.create(Duration.ofSeconds(1), Duration.ofMillis(60), 1 << 20)) {
            // warm up the client (selector thread, executor)
            assertThatThrownBy(() -> fetcher.fetch(server.uri(), CacheValidators.NONE)).isInstanceOf(FetchException.class);
            int threadsBefore = ManagementFactory.getThreadMXBean().getThreadCount();
            for (int i = 0; i < 200; i++) {
                assertThatThrownBy(() -> fetcher.fetch(server.uri(), CacheValidators.NONE))
                        .isInstanceOf(FetchException.class)
                        // a stalled body: no usable status (the exact text is TimeoutMessageRaceAdversaryTest's job)
                        .satisfies(e -> assertThat(((FetchException) e).statusCode()).isEqualTo(-1));
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (closedByClient.get() < 201 && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            int threadsAfter = ManagementFactory.getThreadMXBean().getThreadCount();
            assertThat(closedByClient.get()).as("connections closed by the client after the deadline").isEqualTo(201);
            assertThat(threadsAfter - threadsBefore).as("thread growth after 200 stalled requests").isLessThan(20);
        }
    }

    /** Chunked body (no Content-Length) larger than the limit, over a real socket. */
    @Test
    void chunkedBodyOverTheLimitFailsFast() throws Exception {
        try (Server server = new Server(s -> {
            try (s) {
                readRequestHead(s.getInputStream());
                OutputStream out = s.getOutputStream();
                out.write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                byte[] chunk = new byte[4096];
                for (int i = 0; i < 10_000; i++) { // 40 MB if nobody stops us
                    out.write((Integer.toHexString(chunk.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(chunk);
                    out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                }
                out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            } catch (IOException e) {
                // client hung up: expected
            }
        }); OutboundHttpFetcher fetcher = LoopbackFetchers.create(Duration.ofSeconds(1), Duration.ofSeconds(20), 64 * 1024)) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> fetcher.fetch(server.uri(), CacheValidators.NONE))
                    .isInstanceOf(FetchException.class)
                    .hasMessageContaining("limit");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        }
    }

    /** A fetcher used after close() must fail with a FetchException, not an unchecked exception or a hang. */
    @Test
    void fetchAfterCloseFailsWithAFetchException() throws Exception {
        try (Server server = new Server(s -> {
            try (s) {
                readRequestHead(s.getInputStream());
                s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
                        .getBytes(StandardCharsets.US_ASCII));
            } catch (IOException e) {
                // ignore
            }
        })) {
            OutboundHttpFetcher fetcher = LoopbackFetchers.create(Duration.ofSeconds(1), Duration.ofSeconds(2), 1024);
            fetcher.fetch(server.uri(), CacheValidators.NONE);
            fetcher.close();
            long start = System.nanoTime();
            assertThatThrownBy(() -> fetcher.fetch(server.uri(), CacheValidators.NONE))
                    .isInstanceOf(FetchException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        }
    }

    /**
     * An error status whose body stalls: the status is known as soon as the headers arrive, but the fetcher
     * drains the discarded body until the deadline and then reports a timeout without the status.
     */
    @Test
    void errorStatusWithStalledBodyIsReportedWithItsStatusWithoutWaitingForTheDeadline() throws Exception {
        try (Server server = new Server(s -> {
            try (s) {
                readRequestHead(s.getInputStream());
                OutputStream out = s.getOutputStream();
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 100000\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
                Thread.sleep(10_000);
            } catch (IOException | InterruptedException e) {
                // ignore
            }
        }); OutboundHttpFetcher fetcher = LoopbackFetchers.create(Duration.ofSeconds(1), Duration.ofSeconds(3), 1024)) {
            long start = System.nanoTime();
            FetchException e = (FetchException) org.assertj.core.api.Assertions.catchThrowable(
                    () -> fetcher.fetch(server.uri(), CacheValidators.NONE));
            Duration took = Duration.ofNanos(System.nanoTime() - start);
            assertThat(e.getMessage()).contains("404");
            assertThat(took).isLessThan(Duration.ofSeconds(2));
        }
    }
}
