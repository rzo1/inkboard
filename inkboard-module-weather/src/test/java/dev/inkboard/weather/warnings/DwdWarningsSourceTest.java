package dev.inkboard.weather.warnings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.inkboard.weather.forecast.WeatherFailure;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.http.LoopbackFetchers;
import dev.inkboard.weather.http.OutboundHttpFetcher;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** The production source over loopback HTTP: query, parse, deduplicate, and the deadline over the body. */
class DwdWarningsSourceTest {

    private static final Clock CLOCK = Clock.fixed(WarningFixtures.DEMO_FETCHED, ZoneOffset.UTC);

    @Test
    void fetchesParsesAndDeduplicates() throws Exception {
        AtomicReference<URI> asked = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/geoserver/dwd/ows", exchange -> {
            asked.set(exchange.getRequestURI());
            byte[] body = WarningFixtures.bytes(WarningFixtures.DEMO);
            exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try (OutboundHttpFetcher fetcher = LoopbackFetchers.create()) {
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/geoserver/dwd/ows";
            DwdWarningsSource source = new DwdWarningsSource(fetcher, location -> WfsQuery.uri(base, location), CLOCK);
            WarningSet set = source.fetch(WarningFixtures.LAUFFEN);
            assertThat(set.fetchedAt()).isEqualTo(WarningFixtures.DEMO_FETCHED);
            assertThat(set).isEqualTo(WarningFixtures.demoSet());
            assertThat(asked.get().getQuery()).contains("POINT(49.070 9.150)");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void anErrorStatusIsAnHttpFailure() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();
        try (OutboundHttpFetcher fetcher = LoopbackFetchers.create()) {
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/ows";
            DwdWarningsSource source = new DwdWarningsSource(fetcher, location -> WfsQuery.uri(base, location), CLOCK);
            assertThatThrownBy(() -> source.fetch(WarningFixtures.LAUFFEN)).isInstanceOf(FetchException.class)
                    .satisfies(e -> assertThat(WeatherFailure.of(e)).isEqualTo(WeatherFailure.HTTP_STATUS));
        } finally {
            server.stop(0);
        }
    }

    /**
     * Mandatory rule: one deadline over the whole exchange including the body. A peer that sends the headers and
     * part of the body and then stalls ends in a timeout error within the deadline (loopback socket).
     */
    @Test
    void aBodyThatStallsAfterTheHeadersTimesOut() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "warnings-stall");
            t.setDaemon(true);
            return t;
        });
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                OutboundHttpFetcher fetcher = LoopbackFetchers.create(Duration.ofSeconds(1), Duration.ofSeconds(1),
                        1 << 20)) {
            pool.submit(() -> {
                try (Socket socket = server.accept()) {
                    InputStream in = socket.getInputStream();
                    int last4 = 0;
                    int b;
                    while ((b = in.read()) >= 0) {
                        last4 = (last4 << 8) | b;
                        if (last4 == 0x0D0A0D0A) {
                            break;
                        }
                    }
                    OutputStream out = socket.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 5000\r\n\r\n"
                            + "{\"type\":\"FeatureCollection\",").getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    done.await(30, TimeUnit.SECONDS);
                } catch (Exception e) {
                    // the client gave up
                }
                return null;
            });
            String base = "http://127.0.0.1:" + server.getLocalPort() + "/ows";
            DwdWarningsSource source = new DwdWarningsSource(fetcher, location -> WfsQuery.uri(base, location), CLOCK);
            long start = System.nanoTime();
            assertThatThrownBy(() -> source.fetch(WarningFixtures.LAUFFEN)).isInstanceOf(FetchException.class)
                    .satisfies(e -> assertThat(WeatherFailure.of(e)).isEqualTo(WeatherFailure.TIMEOUT));
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        } finally {
            done.countDown();
            pool.shutdownNow();
        }
    }
}
