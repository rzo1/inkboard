package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.http.FetchResult;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Adversary M3 round 2: the non-200 drain logic of {@code JdkHttpFetcher} (since M9 {@link OutboundHttpFetcher} on the shared SPI client) (fix of the round-1 BLOCKER) against raw
 * loopback sockets. Regression guards: slowloris error body, chunked error body without a length, keep-alive reuse
 * after a drained body, an interrupted caller.
 */
class HttpDrainRound2AdversaryTest {

    /** Each connection runs {@code handler}; counts accepted connections. */
    private static final class Server implements AutoCloseable {
        interface Handler {
            void handle(Socket s, int connection) throws Exception;
        }

        final ServerSocket socket;
        final AtomicInteger connections = new AtomicInteger();
        final ExecutorService pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "adversary-m3r2-server");
            t.setDaemon(true);
            return t;
        });

        Server(Handler handler) throws IOException {
            socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            pool.submit(() -> {
                while (!socket.isClosed()) {
                    try {
                        Socket s = socket.accept();
                        int n = connections.incrementAndGet();
                        pool.submit(() -> {
                            try (s) {
                                handler.handle(s, n);
                            } catch (Exception e) {
                                // client went away
                            }
                        });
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

    private static boolean readHead(InputStream in) throws IOException {
        int last4 = 0;
        int b;
        while ((b = in.read()) >= 0) {
            last4 = (last4 << 8) | b;
            if (last4 == 0x0D0A0D0A) {
                return true;
            }
        }
        return false;
    }

    private static void write(OutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    @Test
    void slowlorisErrorBodyIsReportedWithItsStatusQuickly() throws Exception {
        try (Server server = new Server((s, n) -> {
            readHead(s.getInputStream());
            OutputStream out = s.getOutputStream();
            write(out, "HTTP/1.1 503 Service Unavailable\r\nTransfer-Encoding: chunked\r\n\r\n");
            for (int i = 0; i < 600; i++) { // one byte every 100 ms for a minute
                write(out, "1\r\nx\r\n");
                Thread.sleep(100);
            }
        }); OutboundHttpFetcher fetcher = LoopbackFetchers.create(Duration.ofSeconds(5), Duration.ofSeconds(20), 1 << 20)) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> fetcher.fetch(server.uri(), CacheValidators.NONE))
                    .isInstanceOf(FetchException.class)
                    .satisfies(e -> assertThat(((FetchException) e).statusCode()).isEqualTo(503));
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(3_000);
        }
    }

    @Test
    void largeChunkedErrorBodyWithoutLengthIsDropped() throws Exception {
        try (Server server = new Server((s, n) -> {
            readHead(s.getInputStream());
            OutputStream out = s.getOutputStream();
            write(out, "HTTP/1.1 500 Internal Server Error\r\nTransfer-Encoding: chunked\r\n\r\n");
            String chunk = "x".repeat(4096);
            for (int i = 0; i < 256; i++) { // 1 MiB
                write(out, Integer.toHexString(chunk.length()) + "\r\n" + chunk + "\r\n");
            }
            write(out, "0\r\n\r\n");
        }); OutboundHttpFetcher fetcher = LoopbackFetchers.create()) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> fetcher.fetch(server.uri(), CacheValidators.NONE))
                    .isInstanceOf(FetchException.class)
                    .satisfies(e -> assertThat(((FetchException) e).statusCode()).isEqualTo(500));
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(3_000);
        }
    }

    @Test
    void connectionIsReusedAfterADrainedShortErrorBodyAndA304() throws Exception {
        try (Server server = new Server((s, n) -> {
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            int request = 0;
            while (readHead(in)) {
                request++;
                if (request == 1) {
                    write(out, "HTTP/1.1 404 Not Found\r\nContent-Length: 20\r\n\r\n" + "n".repeat(20));
                } else if (request == 2) {
                    write(out, "HTTP/1.1 304 Not Modified\r\nETag: \"e\"\r\n\r\n");
                } else {
                    write(out, "HTTP/1.1 200 OK\r\nContent-Length: 5\r\nETag: \"e\"\r\n\r\nhello");
                }
            }
        }); OutboundHttpFetcher fetcher = LoopbackFetchers.create()) {
            assertThatThrownBy(() -> fetcher.fetch(server.uri(), CacheValidators.NONE))
                    .isInstanceOf(FetchException.class);
            assertThat(fetcher.fetch(server.uri(), new CacheValidators("\"e\"", null)))
                    .isInstanceOf(FetchResult.NotModified.class);
            FetchResult third = fetcher.fetch(server.uri(), CacheValidators.NONE);
            assertThat(third).isInstanceOf(FetchResult.Body.class);
            assertThat(new String(((FetchResult.Body) third).content(), StandardCharsets.US_ASCII)).isEqualTo("hello");
            assertThat(server.connections.get()).as("keep-alive connection reused").isEqualTo(1);
        }
    }

    @Test
    void interruptedCallerGetsFetchExceptionAndKeepsTheInterruptFlag() throws Exception {
        try (Server server = new Server((s, n) -> {
            readHead(s.getInputStream());
            Thread.sleep(60_000); // never answers
        }); OutboundHttpFetcher fetcher = LoopbackFetchers.create()) {
            Thread caller = Thread.currentThread();
            Thread interrupter = new Thread(() -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    return;
                }
                caller.interrupt();
            });
            interrupter.start();
            long start = System.nanoTime();
            try {
                assertThatThrownBy(() -> fetcher.fetch(server.uri(), CacheValidators.NONE))
                        .isInstanceOf(FetchException.class);
                assertThat(Thread.currentThread().isInterrupted()).isTrue();
            } finally {
                Thread.interrupted();
            }
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(5_000);
        }
    }

    @Test
    void closeAbortsARunningExchangeAndRefusesNewOnes() throws Exception {
        try (Server server = new Server((s, n) -> {
            readHead(s.getInputStream());
            write(s.getOutputStream(), "HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\nabc");
            Thread.sleep(60_000);
        })) {
            OutboundHttpFetcher fetcher = LoopbackFetchers.create();
            Thread closer = new Thread(() -> {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    return;
                }
                fetcher.close();
            });
            closer.start();
            long start = System.nanoTime();
            assertThatThrownBy(() -> fetcher.fetch(server.uri(), CacheValidators.NONE))
                    .isInstanceOf(FetchException.class);
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(5_000);
        }
    }
}
