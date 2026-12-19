package dev.inkboard.spi.net.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.OutboundHttp;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.net.http.OutboundHttpException.Kind;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * {@link OutboundHttpClient} on {@link JdkOutboundTransport} against raw loopback sockets: the one deadline over the
 * whole exchange (stall after the headers, stall in the middle of the body, slow drip, no headers, DNS/guard time
 * inside the deadline), the body policy (size cap, non-2xx drain or drop, gzip), HTTP/1.1, redirects with the guard
 * on every hop, request details (REPORT body, conditional and secret headers, User-Agent), interrupt and abort.
 */
@Timeout(60)
class OutboundHttpLoopbackTest {

    /** Loopback allowed (tests only), the JVM resolver. */
    private static final UrlGuard LOOPBACK = new UrlGuard(UrlGuardPolicy.DEFAULT.withLoopback(true), HostResolver.system());

    private static OutboundHttpClient client() {
        return new OutboundHttpClient(LOOPBACK, new JdkOutboundTransport(Duration.ofSeconds(2)));
    }

    private static OutboundHttpException failure(OutboundHttpClient client, OutboundRequest request) {
        return catchThrowableOfType(OutboundHttpException.class, () -> client.execute(request));
    }

    private static Duration since(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }

    @Test
    void stallAfterTheHeadersEndsInATimeoutAtTheDeadline() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            c.readRequest();
            c.write("HTTP/1.1 200 OK\r\nContent-Type: text/calendar\r\nContent-Length: 1000\r\n\r\n");
            c.stall(); // never sends the body, never closes
        }); OutboundHttpClient http = client()) {
            long start = System.nanoTime();
            OutboundHttpException e = failure(http, OutboundRequest.get(peer.uri("/private-s3cr3t/basic.ics?token=t0k"))
                    .timeout(Duration.ofMillis(700)));
            assertThat(e.kind()).isEqualTo(Kind.TIMEOUT);
            assertThat(e.getMessage()).contains("127.0.0.1").contains("did not complete within 700 ms")
                    .contains("timeout").doesNotContain("s3cr3t").doesNotContain("t0k");
            assertThat(since(start)).isGreaterThanOrEqualTo(Duration.ofMillis(650)).isLessThan(Duration.ofSeconds(3));
        }
    }

    @Test
    void stallInTheMiddleOfTheBodyEndsInATimeoutAtTheDeadline() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            c.readRequest();
            c.write("HTTP/1.1 200 OK\r\nContent-Length: 100000\r\n\r\n");
            c.write(new byte[50_000]); // half of the body, then nothing
            c.stall();
        }); OutboundHttpClient http = client()) {
            long start = System.nanoTime();
            assertThat(failure(http, OutboundRequest.get(peer.uri("/x.kmz")).timeout(Duration.ofMillis(800))).kind())
                    .isEqualTo(Kind.TIMEOUT);
            assertThat(since(start)).isGreaterThanOrEqualTo(Duration.ofMillis(750)).isLessThan(Duration.ofSeconds(3));
        }
    }

    @Test
    void aSlowDripWhereEveryReadIsInTimeButTheWholeIsNotEndsAtTheDeadline() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            c.readRequest();
            c.write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n");
            for (int i = 0; i < 400 && !c.released(); i++) {
                c.write("1\r\nX\r\n"); // one byte every 50 ms
                Thread.sleep(50);
            }
        }); OutboundHttpClient http = client()) {
            long start = System.nanoTime();
            assertThat(failure(http, OutboundRequest.get(peer.uri("/drip")).timeout(Duration.ofMillis(700))).kind())
                    .isEqualTo(Kind.TIMEOUT);
            assertThat(since(start)).isLessThan(Duration.ofSeconds(3));
        }
    }

    @Test
    void noHeadersAtAllTimesOut() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            c.readRequest();
            c.stall();
        }); OutboundHttpClient http = client()) {
            long start = System.nanoTime();
            assertThat(failure(http, OutboundRequest.get(peer.uri("/")).timeout(Duration.ofMillis(500))).kind())
                    .isEqualTo(Kind.TIMEOUT);
            assertThat(since(start)).isLessThan(Duration.ofSeconds(3));
        }
    }

    /**
     * The guard's DNS lookup counts against the same deadline as the exchange: a lookup of 600 ms plus a body that
     * needs 600 ms more does not fit into one second, although each alone would.
     */
    @Test
    void dnsAndGuardTimeIsCountedInsideTheDeadline() throws Exception {
        HostResolver slowDns = host -> {
            try {
                Thread.sleep(600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return List.of(InetAddress.getLoopbackAddress());
        };
        UrlGuard guard = new UrlGuard(UrlGuardPolicy.DEFAULT.withLoopback(true), slowDns);
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            c.readRequest();
            c.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n");
            Thread.sleep(600);
            c.write("ok");
            c.stall();
        }); OutboundHttpClient http = new OutboundHttpClient(guard, new JdkOutboundTransport())) {
            long start = System.nanoTime();
            assertThat(failure(http, OutboundRequest.get(peer.uri("/")).timeout(Duration.ofSeconds(1))).kind())
                    .isEqualTo(Kind.TIMEOUT);
            assertThat(since(start)).isGreaterThanOrEqualTo(Duration.ofMillis(950)).isLessThan(Duration.ofMillis(2500));
            // the same exchange with enough time succeeds
            OutboundResponse ok = http.execute(OutboundRequest.get(peer.uri("/")).timeout(Duration.ofSeconds(5)));
            assertThat(ok.body()).asString().isEqualTo("ok");
        }
    }

    @Test
    void chunkedBodyWithoutLengthIsCutOffAtTheCap() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            c.readRequest();
            c.write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n");
            String chunk = "x".repeat(4096);
            for (int i = 0; i < 10_000 && !c.released(); i++) { // 40 MB if nobody stops us
                c.write(Integer.toHexString(chunk.length()) + "\r\n" + chunk + "\r\n");
            }
        }); OutboundHttpClient http = client()) {
            long start = System.nanoTime();
            OutboundHttpException e = failure(http, OutboundRequest.get(peer.uri("/big?k=s3cr3t")).maxBodyBytes(16 * 1024));
            assertThat(e.kind()).isEqualTo(Kind.TOO_LARGE);
            assertThat(e.getMessage()).contains("limit").doesNotContain("s3cr3t")
                    .doesNotContainIgnoringCase("stream").doesNotContain("cancel");
            assertThat(since(start)).isLessThan(Duration.ofSeconds(5));
        }
    }

    @Test
    void declaredTooLargeBodyIsRejectedWithoutReadingAndUndeclaredOneWhileReceiving() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            String head = c.readRequest();
            if (head.contains("/declared")) {
                c.write("HTTP/1.1 200 OK\r\nContent-Length: 1000000\r\nConnection: close\r\n\r\n");
                c.write(new byte[1_000_000]);
            } else {
                c.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n"); // body until the connection closes
                c.write(new byte[50_000]);
            }
        }); OutboundHttpClient http = client()) {
            OutboundHttpException declared = failure(http, OutboundRequest.get(peer.uri("/declared")).maxBodyBytes(1000));
            assertThat(declared.kind()).isEqualTo(Kind.TOO_LARGE);
            assertThat(declared.getMessage()).contains("1000000");
            assertThat(failure(http, OutboundRequest.get(peer.uri("/undeclared")).maxBodyBytes(1000)).kind())
                    .isEqualTo(Kind.TOO_LARGE);
            // exactly at the cap is fine
            assertThat(http.execute(OutboundRequest.get(peer.uri("/undeclared")).maxBodyBytes(50_000)).body())
                    .hasSize(50_000);
        }
    }

    @Test
    void gzipIsDecodedAndCappedAfterDecoding() throws Exception {
        byte[] json = gzip("{\"ok\":\"Tübingen\"}".getBytes(StandardCharsets.UTF_8));
        byte[] bomb = gzip(new byte[1_000_000]);
        assertThat(bomb.length).isLessThan(5000);
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            String head = c.readRequest();
            byte[] body = head.contains("/bomb") ? bomb : json;
            c.write("HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Length: " + body.length
                    + "\r\nConnection: close\r\n\r\n");
            c.write(body);
        }); OutboundHttpClient http = client()) {
            OutboundResponse response = http.execute(OutboundRequest.get(peer.uri("/json")).header("Accept-Encoding", "gzip"));
            assertThat(new String(response.body(), StandardCharsets.UTF_8)).isEqualTo("{\"ok\":\"Tübingen\"}");
            assertThat(peer.heads.getFirst().toLowerCase(Locale.ROOT)).contains("accept-encoding: gzip");
            assertThat(failure(http, OutboundRequest.get(peer.uri("/bomb")).maxBodyBytes(100_000)).kind())
                    .isEqualTo(Kind.TOO_LARGE);
        }
    }

    @Test
    void aShortErrorBodyIsDrainedAndKeptAndTheConnectionIsReused() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            int request = 0;
            while (c.readRequest() != null) {
                request++;
                if (request == 1) {
                    c.write("HTTP/1.1 404 Not Found\r\nContent-Type: application/json\r\nContent-Length: 27\r\n\r\n"
                            + "{\"error\":\"unknown station\"}");
                } else if (request == 2) {
                    c.write("HTTP/1.1 304 Not Modified\r\nETag: \"e2\"\r\n\r\n");
                } else {
                    c.write("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nETag: \"e3\"\r\n"
                            + "Last-Modified: Sun, 06 Dec 2026 10:15:04 GMT\r\n\r\nhello");
                }
            }
        }); OutboundHttpClient http = client()) {
            OutboundResponse notFound = http.execute(OutboundRequest.get(peer.uri("/a")));
            assertThat(notFound.status()).isEqualTo(404);
            assertThat(notFound.bodyComplete()).isTrue();
            assertThat(new String(notFound.body(), StandardCharsets.UTF_8)).contains("unknown station");

            OutboundResponse notModified = http.execute(OutboundRequest.get(peer.uri("/a")).ifNoneMatch("\"e1\""));
            assertThat(notModified.isNotModified()).isTrue();
            assertThat(notModified.etag()).isEqualTo("\"e2\"");

            OutboundResponse ok = http.execute(OutboundRequest.get(peer.uri("/a")));
            assertThat(ok.body()).asString().isEqualTo("hello");
            assertThat(ok.etag()).isEqualTo("\"e3\"");
            assertThat(ok.lastModified()).isEqualTo("Sun, 06 Dec 2026 10:15:04 GMT");
            assertThat(peer.connections).as("keep-alive connection reused").hasValue(1);
            assertThat(peer.heads.get(1)).contains("If-None-Match: \"e1\"");
        }
    }

    @Test
    void errorStatusesAreReportedAtOnceWhateverTheirBodyDoes() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            String head = c.readRequest();
            if (head.contains("/slowloris")) {
                c.write("HTTP/1.1 503 Service Unavailable\r\nTransfer-Encoding: chunked\r\n\r\n");
                for (int i = 0; i < 600 && !c.released(); i++) { // one byte every 100 ms for a minute
                    c.write("1\r\nx\r\n");
                    Thread.sleep(100);
                }
            } else if (head.contains("/large")) {
                c.write("HTTP/1.1 500 Internal Server Error\r\nTransfer-Encoding: chunked\r\n\r\n");
                String chunk = "x".repeat(4096);
                for (int i = 0; i < 256 && !c.released(); i++) { // 1 MiB
                    c.write(Integer.toHexString(chunk.length()) + "\r\n" + chunk + "\r\n");
                }
                c.write("0\r\n\r\n");
            } else {
                c.write("HTTP/1.1 404 Not Found\r\nContent-Length: 100000\r\n\r\n");
                c.stall();
            }
        }); OutboundHttpClient http = client()) {
            for (String path : List.of("/slowloris", "/large", "/stalled")) {
                long start = System.nanoTime();
                OutboundResponse response = http.execute(OutboundRequest.get(peer.uri(path)).timeout(Duration.ofSeconds(20)));
                assertThat(response.status()).as(path).isIn(503, 500, 404);
                assertThat(response.bodyComplete()).as(path).isFalse();
                assertThat(response.body()).as(path).isEmpty();
                assertThat(since(start)).as(path).isLessThan(Duration.ofSeconds(3));
            }
        }
    }

    @Test
    void requestsAreHttp11WithoutUpgradeWithTheNeutralUserAgentAndNoProxy() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            c.readRequest();
            c.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        }); OutboundHttpClient http = client()) {
            http.execute(OutboundRequest.get(peer.uri("/nvbw/XML_DM_REQUEST")).header("User-Agent", "Mozilla/5.0 (me)"));
            String head = peer.heads.getFirst();
            assertThat(head).startsWith("GET /nvbw/XML_DM_REQUEST HTTP/1.1\r\n");
            assertThat(head.toLowerCase(Locale.ROOT)).doesNotContain("upgrade:").doesNotContain("http2-settings")
                    .contains("user-agent: " + OutboundHttp.USER_AGENT.toLowerCase(Locale.ROOT))
                    .doesNotContain("(me)"); // the caller's own User-Agent is replaced, not added
        }
        assertThat(OutboundHttp.USER_AGENT).doesNotContain("@").doesNotContain("http");
    }

    @Test
    void reportIsSentWithItsBodyAndBasicAuthAndRepeatedOnASameOriginRedirect() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            while (true) {
                String head = c.readRequest();
                if (head == null) {
                    return;
                }
                if (head.startsWith("REPORT /cal ")) {
                    c.write("HTTP/1.1 301 Moved Permanently\r\nLocation: /cal/\r\nContent-Length: 0\r\n\r\n");
                } else {
                    c.write("HTTP/1.1 207 Multi-Status\r\nContent-Type: application/xml\r\nContent-Length: 16\r\n\r\n"
                            + "<multistatus/>\r\n");
                }
            }
        }); OutboundHttpClient http = client()) {
            OutboundResponse response = http.execute(OutboundRequest.of("REPORT", peer.uri("/cal"),
                            "<C:calendar-query/>".getBytes(StandardCharsets.UTF_8))
                    .header("Depth", "1").header("Content-Type", "application/xml; charset=utf-8")
                    .basicAuth("max", "app-pw"));
            assertThat(response.status()).isEqualTo(207);
            assertThat(response.uri()).isEqualTo(peer.uri("/cal/"));
            assertThat(peer.heads).hasSize(2);
            for (String head : peer.heads) {
                assertThat(head).startsWith("REPORT /cal").contains("Depth: 1").contains("Authorization: Basic ")
                        .endsWith("<C:calendar-query/>");
            }
        }
    }

    @Test
    void redirectToAnotherPortDropsSecretsAndARedirectToMetadataIsBlocked() throws Exception {
        try (LoopbackPeer target = new LoopbackPeer(c -> {
            c.readRequest();
            c.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok");
        }); LoopbackPeer origin = new LoopbackPeer(c -> {
            String head = c.readRequest();
            String location = head.contains("/meta") ? "http://169.254.169.254/latest/meta-data/"
                    : "http://127.0.0.1:" + target.port() + "/moved";
            c.write("HTTP/1.1 302 Found\r\nLocation: " + location + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
        }); OutboundHttpClient http = client()) {
            OutboundResponse response = http.execute(OutboundRequest.get(origin.uri("/start"))
                    .basicAuth("max", "pw").secretHeader("X-Api-Key", "k3y").header("Accept", "text/calendar"));
            assertThat(response.body()).asString().isEqualTo("ok");
            String moved = target.heads.getFirst();
            assertThat(moved).doesNotContain("Authorization").doesNotContain("k3y").contains("Accept: text/calendar");

            OutboundHttpException blocked = failure(http, OutboundRequest.get(origin.uri("/meta")));
            assertThat(blocked.kind()).isEqualTo(Kind.BLOCKED);
            assertThat(target.connections).hasValue(1);
        }
    }

    @Test
    void anInvalidHeaderValueIsRefusedWithoutTheValueAndNothingIsSent() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> c.readRequest()); OutboundHttpClient http = client()) {
            OutboundHttpException e = failure(http, OutboundRequest.get(peer.uri("/"))
                    .secretHeader("X-Api-Key", "SECRET-1\r\nX-Injected: 1"));
            assertThat(e.kind()).isEqualTo(Kind.INVALID_REQUEST);
            assertThat(e.getMessage()).contains("X-Api-Key").doesNotContain("SECRET-1");
            assertThat(e).hasNoCause();
            assertThat(peer.heads).isEmpty();
        }
    }

    @Test
    void connectionRefusedIsANetworkError() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = s.getLocalPort();
        }
        try (OutboundHttpClient http = client()) {
            assertThat(failure(http, OutboundRequest.get(URI.create("http://127.0.0.1:" + port + "/"))).kind())
                    .isEqualTo(Kind.NETWORK);
        }
    }

    @Test
    void closeAbortsARunningExchangeAtOnceAndRefusesNewOnes() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            c.readRequest();
            c.write("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\n{\"partial\":");
            c.stall();
        })) {
            OutboundHttpClient http = client();
            CompletableFuture<OutboundHttpException> outcome = CompletableFuture.supplyAsync(
                    () -> failure(http, OutboundRequest.get(peer.uri("/")).timeout(Duration.ofSeconds(20))));
            long waitUntil = System.nanoTime() + Duration.ofSeconds(3).toNanos();
            while (peer.heads.isEmpty() && System.nanoTime() < waitUntil) {
                Thread.sleep(10);
            }
            Thread.sleep(100);
            long start = System.nanoTime();
            http.close();
            OutboundHttpException e = outcome.get(3, TimeUnit.SECONDS);
            assertThat(since(start)).as("abort, not the 20 s deadline").isLessThan(Duration.ofSeconds(2));
            assertThat(e.kind()).isEqualTo(Kind.ABORTED);
            // an expected end at shutdown: no cause, so callers log one line without a stack trace
            assertThat(e).hasMessageContaining("aborted: server stopping").hasNoCause();
            assertThat(failure(http, OutboundRequest.get(peer.uri("/"))).kind()).isEqualTo(Kind.ABORTED);
        }
    }

    @Test
    void anInterruptedCallerGetsInterruptedAndKeepsItsFlag() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            c.readRequest();
            c.stall();
        }); OutboundHttpClient http = client()) {
            Thread caller = Thread.currentThread();
            Thread interrupter = Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    return;
                }
                caller.interrupt();
            });
            long start = System.nanoTime();
            try {
                assertThat(failure(http, OutboundRequest.get(peer.uri("/"))).kind()).isEqualTo(Kind.INTERRUPTED);
                assertThat(Thread.currentThread().isInterrupted()).isTrue();
            } finally {
                Thread.interrupted();
                interrupter.join();
            }
            assertThat(since(start)).isLessThan(Duration.ofSeconds(5));
        }
    }

    /**
     * The JDK's header timer and the deadline end at the same instant; whichever fires first, a stalled exchange
     * gives one outcome (adversary M3 round 2: two different messages made a test flaky).
     */
    @Test
    void aStalledExchangeAlwaysGivesTheSameDeadlineOutcome() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            c.readRequest();
            c.stall(); // never answers: no headers
        }); OutboundHttpClient http = client()) {
            Map<String, Integer> outcomes = new TreeMap<>();
            for (int i = 0; i < 50; i++) {
                OutboundHttpException e = failure(http, OutboundRequest.get(peer.uri("/")).timeout(Duration.ofMillis(60)));
                outcomes.merge(e.kind() + ": " + e.getMessage().replaceAll("127\\.0\\.0\\.1:\\d+", "peer"), 1,
                        Integer::sum);
            }
            assertThat(outcomes.keySet()).as("outcomes of 50 identical stalled exchanges: %s", outcomes)
                    .containsExactly("TIMEOUT: GET http://peer/ did not complete within 60 ms "
                            + "(timeout of the whole exchange)");
        }
    }

    /** 200 stalled bodies: every one ends at the deadline, the client closes each connection, no thread leak. */
    @Test
    void stalledBodiesLeakNeitherThreadsNorConnections() throws Exception {
        try (LoopbackPeer peer = new LoopbackPeer(c -> {
            c.readRequest();
            c.write("HTTP/1.1 200 OK\r\nContent-Length: 100000\r\n\r\n");
            c.write(new byte[16]);
            c.awaitClientClose(10_000);
        }); OutboundHttpClient http = client()) {
            failure(http, OutboundRequest.get(peer.uri("/")).timeout(Duration.ofMillis(60))); // warm up
            int threadsBefore = ManagementFactory.getThreadMXBean().getThreadCount();
            for (int i = 0; i < 200; i++) {
                assertThat(failure(http, OutboundRequest.get(peer.uri("/")).timeout(Duration.ofMillis(60))).kind())
                        .isEqualTo(Kind.TIMEOUT);
            }
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (peer.closedByClient.get() < 201 && System.nanoTime() < until) {
                Thread.sleep(20);
            }
            assertThat(peer.closedByClient).as("connections closed by the client after the deadline").hasValue(201);
            assertThat(ManagementFactory.getThreadMXBean().getThreadCount() - threadsBefore)
                    .as("thread growth after 200 stalled requests").isLessThan(20);
        }
    }

    private static byte[] gzip(byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(data);
        }
        return out.toByteArray();
    }
}
