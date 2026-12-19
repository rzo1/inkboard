package dev.inkboard.transit.testsupport;

import com.sun.net.httpserver.HttpServer;
import dev.inkboard.transit.TestSupport;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * A loopback EFA rapidJSON server: {@code XML_DM_REQUEST} answers with the current departure fixture,
 * {@code XML_STOPFINDER_REQUEST} with the Lauffen stop finder fixture. Records every request path + query.
 */
public final class EfaStub implements AutoCloseable {

    private final HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile String departures = TestSupport.fixture("efa/efa-bw-dm-lauffen-bahnhof-mon-0630-recorded-2026-12-06.json");
    private volatile int status = 200;
    /** While set, every request waits (at most 30 s) until {@link #release()}; {@link #held} counts arrivals. */
    private volatile CountDownLatch gate;
    private volatile CountDownLatch held = new CountDownLatch(1);

    public EfaStub() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newFixedThreadPool(2));
        server.createContext("/", exchange -> {
            URI uri = exchange.getRequestURI();
            requests.add(uri.getPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()));
            CountDownLatch waitFor = gate;
            if (waitFor != null) {
                held.countDown();
                try {
                    waitFor.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            String body = uri.getPath().endsWith("XML_STOPFINDER_REQUEST")
                    ? TestSupport.fixture("efa/efa-bw-stopfinder-lauffen-2026-12-06.json") : departures;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    /** Base URL like {@code http://127.0.0.1:<port>/nvbw}. */
    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/nvbw";
    }

    public List<String> requests() {
        return requests;
    }

    public List<String> departureRequests() {
        return requests.stream().filter(r -> r.contains("XML_DM_REQUEST")).toList();
    }

    public EfaStub departures(String fixturePath) {
        departures = TestSupport.fixture(fixturePath);
        return this;
    }

    public EfaStub status(int value) {
        status = value;
        return this;
    }

    /** From now on requests are held until {@link #release()}. */
    public EfaStub hold() {
        held = new CountDownLatch(1);
        gate = new CountDownLatch(1);
        return this;
    }

    /** Waits until a request is being held. */
    public boolean awaitHeld(long seconds) throws InterruptedException {
        return held.await(seconds, TimeUnit.SECONDS);
    }

    /** Lets held requests (and later ones) answer. */
    public void release() {
        CountDownLatch waiting = gate;
        gate = null;
        if (waiting != null) {
            waiting.countDown();
        }
    }

    public void reset() {
        release();
        requests.clear();
        status = 200;
        departures = TestSupport.fixture("efa/efa-bw-dm-lauffen-bahnhof-mon-0630-recorded-2026-12-06.json");
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
