package dev.inkboard.spi.net.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.net.BlockReason;
import dev.inkboard.spi.net.FakeResolver;
import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.net.http.OutboundHttpException.Kind;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Guard, redirects and the deadline of {@link OutboundHttpClient} against a scripted transport (no sockets): every
 * hop is checked, credentials stay on their origin, one deadline covers the guard's DNS and every hop.
 */
class OutboundHttpClientTest {

    /** Answers from a queue and records every request with the time it had left. */
    static final class ScriptedTransport implements OutboundTransport {

        final List<OutboundRequest> requests = Collections.synchronizedList(new ArrayList<>());
        final List<Duration> remaining = Collections.synchronizedList(new ArrayList<>());
        private final Deque<Function<OutboundRequest, OutboundResponse>> answers = new ArrayDeque<>();
        volatile boolean closed;

        ScriptedTransport respond(int status, Map<String, List<String>> headers, String body) {
            answers.add(r -> new OutboundResponse(status, r.uri(), headers, body.getBytes(StandardCharsets.UTF_8)));
            return this;
        }

        ScriptedTransport respond(int status, String body) {
            return respond(status, Map.of(), body);
        }

        ScriptedTransport redirect(int status, String location) {
            return respond(status, Map.of("Location", List.of(location)), "");
        }

        ScriptedTransport then(Function<OutboundRequest, OutboundResponse> answer) {
            answers.add(answer);
            return this;
        }

        @Override
        public synchronized OutboundResponse exchange(OutboundRequest request, long deadlineNanos) {
            requests.add(request);
            remaining.add(Duration.ofNanos(deadlineNanos - System.nanoTime()));
            if (answers.isEmpty()) {
                throw new AssertionError("Unexpected request " + request);
            }
            return answers.poll().apply(request);
        }

        OutboundRequest last() {
            return requests.getLast();
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private final FakeResolver dns = new FakeResolver()
            .answer("cal.example.org", "203.0.113.20")
            .answer("cdn.example.net", "198.51.100.7")
            .answer("evil.example.com", "127.0.0.1");
    private final ScriptedTransport transport = new ScriptedTransport();
    private final OutboundHttpClient http = new OutboundHttpClient(new UrlGuard(UrlGuardPolicy.DEFAULT, dns), transport);

    private static OutboundRequest getWithAuth(String url) {
        return OutboundRequest.get(URI.create(url)).basicAuth("max", "secret").header("Accept", "*/*");
    }

    private static Kind kindOf(ThrowingRunnable action) {
        try {
            action.run();
            return null;
        } catch (OutboundHttpException e) {
            return e.kind();
        }
    }

    @FunctionalInterface
    interface ThrowingRunnable {
        void run() throws OutboundHttpException;
    }

    @Test
    void blockedInitialUrlNeverReachesTheTransport() {
        assertThat(kindOf(() -> http.execute(getWithAuth("http://127.0.0.1:8080/admin")))).isEqualTo(Kind.BLOCKED);
        assertThat(kindOf(() -> http.execute(getWithAuth("https://evil.example.com/cal.ics")))).isEqualTo(Kind.BLOCKED);
        assertThat(kindOf(() -> http.execute(OutboundRequest.get(URI.create("file:///etc/passwd")))))
                .isEqualTo(Kind.BLOCKED);
        assertThat(transport.requests).isEmpty();
    }

    @Test
    void theBlockReasonIsPassedOn() {
        assertThatThrownBy(() -> http.execute(OutboundRequest.get(URI.create("http://169.254.169.254/latest/"))))
                .isInstanceOfSatisfying(OutboundHttpException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.BLOCKED);
                    assertThat(e.blockReason()).isEqualTo(BlockReason.CLOUD_METADATA);
                    assertThat(e).hasMessageContaining("169.254.169.254");
                });
    }

    @Test
    void nonRedirectAnswersArePassedThrough() throws Exception {
        transport.respond(404, "nope");

        OutboundResponse response = http.execute(getWithAuth("https://cal.example.org/a.ics"));

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.body()).asString().isEqualTo("nope");
        assertThat(transport.requests).hasSize(1);
    }

    @Test
    void everyRedirectTargetIsCheckedAgain() {
        transport.redirect(302, "https://cdn.example.net/a.ics")
                .redirect(301, "http://169.254.169.254/latest/meta-data/iam/");

        assertThatThrownBy(() -> http.execute(getWithAuth("https://cal.example.org/a.ics")))
                .isInstanceOfSatisfying(OutboundHttpException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.BLOCKED);
                    assertThat(e).hasMessageContaining("169.254.169.254");
                });
        assertThat(transport.requests).extracting(r -> r.uri().getHost())
                .containsExactly("cal.example.org", "cdn.example.net");
    }

    @Test
    void redirectToAHostThatResolvesToLoopbackOrAnotherSchemeIsBlocked() {
        transport.redirect(307, "https://evil.example.com/steal");
        assertThat(kindOf(() -> http.execute(getWithAuth("https://cal.example.org/a.ics")))).isEqualTo(Kind.BLOCKED);

        transport.redirect(302, "file:///etc/passwd");
        assertThat(kindOf(() -> http.execute(getWithAuth("https://cal.example.org/a.ics")))).isEqualTo(Kind.BLOCKED);
        assertThat(transport.requests).hasSize(2);
    }

    @Test
    void fiveRedirectsAreFollowedAndTheSixthFails() throws Exception {
        for (int i = 1; i <= 5; i++) {
            transport.redirect(302, "/hop" + i);
        }
        transport.respond(200, "BEGIN:VCALENDAR");

        OutboundResponse response = http.execute(getWithAuth("https://cal.example.org/start"));

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.uri()).isEqualTo(URI.create("https://cal.example.org/hop5"));
        assertThat(transport.requests).hasSize(6);

        for (int i = 1; i <= 6; i++) {
            transport.redirect(302, "/again" + i);
        }
        assertThatThrownBy(() -> http.execute(getWithAuth("https://cal.example.org/start")))
                .isInstanceOfSatisfying(OutboundHttpException.class, e -> {
                    assertThat(e.kind()).isEqualTo(Kind.REDIRECT);
                    assertThat(e.status()).isEqualTo(302);
                    assertThat(e).hasMessageContaining("Too many redirects");
                });
        assertThat(transport.requests).hasSize(12);
    }

    @Test
    void redirectLimitsAreValidatedAndZeroFailsOnTheFirstRedirect() {
        assertThatThrownBy(() -> OutboundRequest.get(URI.create("https://cal.example.org/")).maxRedirects(6))
                .isInstanceOf(IllegalArgumentException.class);
        transport.redirect(302, "/elsewhere");
        assertThat(kindOf(() -> http.execute(getWithAuth("https://cal.example.org/a").maxRedirects(0))))
                .isEqualTo(Kind.REDIRECT);
    }

    @Test
    void returnRedirectsHandsTheRedirectToTheCallerWithoutFollowingIt() throws Exception {
        transport.redirect(302, "http://169.254.169.254/latest/meta-data");

        OutboundResponse response = http.execute(OutboundRequest.get(URI.create("https://cal.example.org/a"))
                .maxRedirects(OutboundRequest.RETURN_REDIRECTS));

        assertThat(response.status()).isEqualTo(302);
        assertThat(transport.requests).hasSize(1);
    }

    @Test
    void redirectWithoutLocationFails() {
        transport.respond(302, "");

        assertThat(kindOf(() -> http.execute(getWithAuth("https://cal.example.org/a.ics")))).isEqualTo(Kind.REDIRECT);
    }

    @Test
    void secretsAreKeptOnTheSameOriginAndDroppedElsewhere() throws Exception {
        transport.redirect(301, "/moved.ics")
                .redirect(302, "https://cdn.example.net/a.ics")
                .respond(200, "BEGIN:VCALENDAR");

        http.execute(getWithAuth("https://cal.example.org/a.ics").secretHeader("X-Api-Key", "k3y")
                .ifNoneMatch("\"e1\""));

        assertThat(transport.requests.get(1).header("Authorization")).startsWith("Basic ");
        assertThat(transport.requests.get(1).header("X-Api-Key")).isEqualTo("k3y");
        assertThat(transport.requests.get(2).header("Authorization")).isNull();
        assertThat(transport.requests.get(2).header("X-Api-Key")).isNull();
        assertThat(transport.requests.get(2).header("Accept")).isEqualTo("*/*");
        assertThat(transport.requests.get(2).header("If-None-Match")).isEqualTo("\"e1\"");
    }

    @Test
    void secretsAreDroppedOnADowngradeToHttpAndOnAPortChange() {
        assertThat(OutboundHttpClient.follow(getWithAuth("https://cal.example.org/a"), 302,
                URI.create("http://cal.example.org/a")).header("Authorization")).isNull();
        assertThat(OutboundHttpClient.follow(getWithAuth("https://cal.example.org/a"), 302,
                URI.create("https://cal.example.org:8443/a")).header("Authorization")).isNull();
        assertThat(OutboundHttpClient.follow(getWithAuth("https://cal.example.org/a"), 302,
                URI.create("https://CAL.example.org:443/b")).header("Authorization")).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 302, 307, 308})
    void reportIsRepeatedWithItsBody(int status) {
        OutboundRequest report = OutboundRequest.of("REPORT", URI.create("https://cal.example.org/cal"),
                "<query/>".getBytes(StandardCharsets.UTF_8)).header("Depth", "1").header("Content-Type", "application/xml");

        OutboundRequest next = OutboundHttpClient.follow(report, status, URI.create("https://cal.example.org/cal/"));

        assertThat(next.method()).isEqualTo("REPORT");
        assertThat(next.body()).asString().isEqualTo("<query/>");
        assertThat(next.header("Depth")).isEqualTo("1");
    }

    @Test
    void seeOtherTurnsTheRequestIntoAGetAndPostIsTurnedIntoAGetOn302() {
        OutboundRequest report = OutboundRequest.of("REPORT", URI.create("https://cal.example.org/cal"),
                "<query/>".getBytes(StandardCharsets.UTF_8)).header("Content-Type", "application/xml");
        OutboundRequest seeOther = OutboundHttpClient.follow(report, 303, URI.create("https://cal.example.org/x"));
        assertThat(seeOther.method()).isEqualTo("GET");
        assertThat(seeOther.body()).isNull();
        assertThat(seeOther.header("Content-Type")).isNull();

        OutboundRequest post = OutboundRequest.of("POST", URI.create("https://cal.example.org/p"), new byte[] {1})
                .header("Content-Type", "application/json");
        assertThat(OutboundHttpClient.follow(post, 302, URI.create("https://cal.example.org/q")).method())
                .isEqualTo("GET");
        assertThat(OutboundHttpClient.follow(post, 307, URI.create("https://cal.example.org/q")).method())
                .isEqualTo("POST");
    }

    @Test
    void relativeAndSloppyLocationsAreResolved() throws Exception {
        OutboundRequest base = OutboundRequest.get(URI.create("https://cal.example.org/dav/user/cal/"));
        assertThat(OutboundHttpClient.resolve(base, "../other/"))
                .isEqualTo(URI.create("https://cal.example.org/dav/user/other/"));
        assertThat(OutboundHttpClient.resolve(base, "/x y.ics")).isEqualTo(URI.create("https://cal.example.org/x%20y.ics"));
        assertThat(OutboundHttpClient.resolve(base, "//cdn.example.net/a")).isEqualTo(URI.create("https://cdn.example.net/a"));
    }

    @Test
    void requestToStringDoesNotLeakHeaderValuesPathOrQuery() {
        OutboundRequest request = getWithAuth("https://cal.example.org/private-s3cr3t/a.ics?token=t0k3n")
                .secretHeader("X-Api-Key", "k3y");
        assertThat(request.toString()).doesNotContain("secret").doesNotContain("c2VjcmV0").doesNotContain("k3y")
                .doesNotContain("s3cr3t").doesNotContain("t0k3n").contains("cal.example.org");
        assertThat(new OutboundResponse(200, request.uri(), Map.of(), new byte[3]).toString()).doesNotContain("s3cr3t");
    }

    @Test
    void basicAuthIsUtf8AndRefusesAColonInTheUserName() {
        OutboundRequest request = OutboundRequest.get(URI.create("https://cal.example.org/"))
                .basicAuth("max.mustermann@example.org", "äpp-pässwort");
        assertThat(request.header("authorization")).isEqualTo("Basic " + java.util.Base64.getEncoder()
                .encodeToString("max.mustermann@example.org:äpp-pässwort".getBytes(StandardCharsets.UTF_8)));
        assertThat(request.secretHeaders()).containsExactly("authorization");
        assertThatThrownBy(() -> request.basicAuth("a:b", "x")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void conditionalHeadersAreSetVerbatimAndBlankValuesSendNone() {
        OutboundRequest request = OutboundRequest.get(URI.create("https://opendata.dwd.de/x.kmz"))
                .ifNoneMatch(" \"6b1535a8-4697\" ").ifModifiedSince("Sun, 06 Dec 2026 10:15:04 GMT");
        assertThat(request.header("If-None-Match")).isEqualTo("\"6b1535a8-4697\"");
        assertThat(request.header("If-Modified-Since")).isEqualTo("Sun, 06 Dec 2026 10:15:04 GMT");
        OutboundRequest none = request.ifNoneMatch(" ").ifModifiedSince(null);
        assertThat(none.headers()).isEmpty();
    }

    /**
     * [Adversary M2, MAJOR, carried over from the calendar module] The transport receives exactly the host string
     * the guard resolved (no normalization in between): the JVM address cache is keyed by the exact string, so a
     * differently written host would be resolved again, unchecked (DNS rebinding).
     */
    @Test
    void transportReceivesTheSameHostStringTheGuardResolvedOnEveryHop() throws Exception {
        List<String> resolved = Collections.synchronizedList(new ArrayList<>());
        HostResolver recording = host -> {
            resolved.add(host);
            return List.of(InetAddress.ofLiteral("203.0.113.10"));
        };
        OutboundHttpClient client = new OutboundHttpClient(new UrlGuard(UrlGuardPolicy.DEFAULT, recording), transport);
        transport.respond(200, "x");
        client.execute(OutboundRequest.get(URI.create("https://Rebind.Attacker.example./feed.ics")));
        assertThat(resolved).contains(transport.last().uri().getHost());

        transport.redirect(302, "http://Rebind2.Attacker.example./x.ics").respond(200, "x");
        client.execute(OutboundRequest.get(URI.create("https://feeds.example.org/school.ics")));
        assertThat(resolved).contains(transport.last().uri().getHost());
    }

    @Test
    void slowRedirectsEndInATimeoutOfTheWholeFetch() {
        Function<OutboundRequest, OutboundResponse> slowRedirect = r -> {
            sleep(150);
            return new OutboundResponse(302, r.uri(), Map.of("Location", List.of("/hop")), new byte[0]);
        };
        for (int i = 0; i < 6; i++) {
            transport.then(slowRedirect);
        }

        long start = System.nanoTime();
        assertThat(kindOf(() -> http.execute(OutboundRequest.get(URI.create("https://cal.example.org/a.ics"))
                .timeout(Duration.ofMillis(400))))).isEqualTo(Kind.TIMEOUT);
        long millis = (System.nanoTime() - start) / 1_000_000;

        // 5 redirects of 150 ms would take 900 ms: the fetch stops after the deadline of 400 ms
        assertThat(transport.requests.size()).isLessThan(OutboundRequest.MAX_REDIRECTS);
        assertThat(millis).isLessThan(800);
        // every hop got only the time left of the one deadline
        assertThat(transport.remaining).allSatisfy(left -> assertThat(left).isLessThanOrEqualTo(Duration.ofMillis(400)));
        assertThat(transport.remaining.getLast()).isLessThan(transport.remaining.getFirst());
    }

    @Test
    void anEarlierDeadlineOfTheRequestWins() {
        assertThat(kindOf(() -> http.execute(OutboundRequest.get(URI.create("https://cal.example.org/a.ics"))
                .deadline(System.nanoTime() - 1)))).isEqualTo(Kind.TIMEOUT);
        assertThat(transport.requests).isEmpty();
    }

    /** A DNS server that does not answer must not extend the deadline: the guard runs inside it. */
    @Test
    @Timeout(10)
    void aHangingDnsLookupOfTheGuardEndsWithinTheOneDeadline() {
        CountDownLatch release = new CountDownLatch(1);
        HostResolver hanging = host -> {
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return List.of(InetAddress.ofLiteral("203.0.113.10"));
        };
        OutboundHttpClient client = new OutboundHttpClient(new UrlGuard(UrlGuardPolicy.DEFAULT, hanging), transport);
        try {
            long start = System.nanoTime();
            assertThatThrownBy(() -> client.execute(OutboundRequest.get(URI.create("http://dns-hangs.example/?k=s3cr3t"))
                    .timeout(Duration.ofSeconds(1))))
                    .isInstanceOfSatisfying(OutboundHttpException.class, e -> {
                        assertThat(e.kind()).isEqualTo(Kind.TIMEOUT);
                        assertThat(e.getMessage()).contains("timeout").contains("resolving").doesNotContain("s3cr3t");
                    });
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
            assertThat(transport.requests).isEmpty();
        } finally {
            release.countDown();
            client.close();
        }
    }

    /** The guard's time and the exchange's time add up against the one deadline (no fresh budget per step). */
    @Test
    void theTimeOfTheGuardIsTakenFromTheDeadlineOfTheExchange() {
        HostResolver slow = host -> {
            sleep(300);
            return List.of(InetAddress.ofLiteral("203.0.113.10"));
        };
        OutboundHttpClient client = new OutboundHttpClient(new UrlGuard(UrlGuardPolicy.DEFAULT, slow), transport);
        transport.respond(200, "x");
        try {
            client.execute(OutboundRequest.get(URI.create("https://slow-dns.example/")).timeout(Duration.ofSeconds(1)));
        } catch (OutboundHttpException e) {
            throw new AssertionError(e);
        }
        assertThat(transport.remaining.getFirst()).isLessThan(Duration.ofMillis(720));
    }

    @Test
    @Timeout(10)
    void closeAbortsAPendingGuardLookupAndRefusesNewFetches() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch resolving = new CountDownLatch(1);
        HostResolver hanging = host -> { // like a real lookup: ignores interrupts
            resolving.countDown();
            while (release.getCount() > 0) {
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    // not interruptible
                }
            }
            return List.of(InetAddress.ofLiteral("203.0.113.10"));
        };
        OutboundHttpClient client = new OutboundHttpClient(new UrlGuard(UrlGuardPolicy.DEFAULT, hanging), transport);
        try {
            CompletableFuture<Kind> outcome = CompletableFuture.supplyAsync(() -> kindOf(() ->
                    client.execute(OutboundRequest.get(URI.create("https://hangs.example/")))));
            assertThat(resolving.await(5, TimeUnit.SECONDS)).isTrue();
            long start = System.nanoTime();
            client.close();
            assertThat(outcome.get(3, TimeUnit.SECONDS)).isEqualTo(Kind.ABORTED);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
            assertThat(transport.closed).isTrue();
            assertThatThrownBy(() -> client.execute(OutboundRequest.get(URI.create("https://cal.example.org/"))))
                    .isInstanceOfSatisfying(OutboundHttpException.class, e -> {
                        assertThat(e.kind()).isEqualTo(Kind.ABORTED);
                        assertThat(e).hasMessageContaining("aborted: server stopping").hasNoCause();
                    });
        } finally {
            release.countDown();
        }
    }

    @Test
    void requestLimitsAreValidated() {
        URI uri = URI.create("https://cal.example.org/");
        assertThatThrownBy(() -> OutboundRequest.get(uri).timeout(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutboundRequest.get(uri).maxBodyBytes(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutboundRequest.get(uri).maxRedirects(-2)).isInstanceOf(IllegalArgumentException.class);
        assertThat(OutboundRequest.get(uri).maxBodyBytes()).isEqualTo(OutboundRequest.DEFAULT_MAX_BODY_BYTES);
        assertThat(OutboundRequest.get(uri).timeout()).isEqualTo(OutboundRequest.DEFAULT_TIMEOUT);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
