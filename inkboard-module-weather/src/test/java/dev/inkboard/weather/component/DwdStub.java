package dev.inkboard.weather.component;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.inkboard.weather.TestFixtures;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A local stand-in for the two DWD servers on a loopback port: the station catalog and the MOSMIX_L file of
 * Q246 (the real fixtures), with ETag/304 like opendata.dwd.de, and switchable failure modes.
 */
public final class DwdStub implements AutoCloseable {

    public enum Mode {
        /** serve the fixtures */
        OK,
        /** HTTP 503 for everything */
        ERROR,
        /** send the headers of the KMZ, then stall until {@link #release()} */
        STALL_KMZ
    }

    static final String ETAG = "\"q246-2026120609\"";

    private final HttpServer server;
    private final AtomicReference<Mode> mode = new AtomicReference<>(Mode.OK);
    private final AtomicInteger catalogRequests = new AtomicInteger();
    private final AtomicInteger kmzRequests = new AtomicInteger();
    private final AtomicInteger notModified = new AtomicInteger();
    private volatile CountDownLatch stall = new CountDownLatch(1);
    private volatile CountDownLatch stalled = new CountDownLatch(1);

    private DwdStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "dwd-stub");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/catalog/", this::catalog);
        server.createContext("/mosmix/", this::kmz);
        server.start();
    }

    public static DwdStub start() throws IOException {
        return new DwdStub();
    }

    public String catalogUrl() {
        return base() + "/catalog/mosmix_stationskatalog.cfg";
    }

    public String mosmixBaseUrl() {
        return base() + "/mosmix/";
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void mode(Mode value) {
        if (value == Mode.STALL_KMZ) {
            stall = new CountDownLatch(1);
            stalled = new CountDownLatch(1);
        }
        mode.set(value);
    }

    /** Ends a stall: the stalled response is completed. */
    public void release() {
        stall.countDown();
    }

    /** Waits until a KMZ request is stalling. */
    public boolean awaitStalled(long seconds) throws InterruptedException {
        return stalled.await(seconds, TimeUnit.SECONDS);
    }

    /** Back to {@link Mode#OK} with all counters at zero (each test class starts with a clean stub). */
    public void reset() {
        release();
        mode.set(Mode.OK);
        catalogRequests.set(0);
        kmzRequests.set(0);
        notModified.set(0);
    }

    public int catalogRequests() {
        return catalogRequests.get();
    }

    public int kmzRequests() {
        return kmzRequests.get();
    }

    public int notModified() {
        return notModified.get();
    }

    private void catalog(HttpExchange exchange) throws IOException {
        catalogRequests.incrementAndGet();
        if (mode.get() == Mode.ERROR) {
            send(exchange, 503, new byte[0], null);
            return;
        }
        send(exchange, 200, TestFixtures.bytes(TestFixtures.CATALOG), null);
    }

    private void kmz(HttpExchange exchange) throws IOException {
        kmzRequests.incrementAndGet();
        String path = exchange.getRequestURI().getPath();
        Mode current = mode.get();
        if (current == Mode.ERROR) {
            send(exchange, 503, new byte[0], null);
            return;
        }
        if (!path.equals("/mosmix/Q246/kml/MOSMIX_L_LATEST_Q246.kmz")) {
            send(exchange, 404, new byte[0], null);
            return;
        }
        if (current == Mode.STALL_KMZ) {
            byte[] body = TestFixtures.bytes(TestFixtures.KMZ_Q246);
            exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body, 0, 10);
                out.flush();
                stalled.countDown();
                stall.await(60, TimeUnit.SECONDS);
                out.write(body, 10, body.length - 10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                // the client gave up
            }
            return;
        }
        if (ETAG.equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
            notModified.incrementAndGet();
            exchange.getResponseHeaders().add("ETag", ETAG);
            exchange.sendResponseHeaders(304, -1);
            exchange.close();
            return;
        }
        send(exchange, 200, TestFixtures.bytes(TestFixtures.KMZ_Q246), ETAG);
    }

    private static void send(HttpExchange exchange, int status, byte[] body, String etag) throws IOException {
        if (etag != null) {
            exchange.getResponseHeaders().add("ETag", etag);
        }
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    @Override
    public void close() {
        release();
        server.stop(0);
    }
}
