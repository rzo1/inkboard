package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.http.LoopbackFetchers;
import dev.inkboard.weather.http.OutboundHttpFetcher;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Adversary M3 round 2, MINOR (fixed; no longer opt-in): the root cause of the flaky
 * {@code HttpRound2ProbeTest.twoHundredStalledBodiesLeakNeitherThreadsNorConnections}.
 *
 * <p>{@code JdkHttpFetcher} arms <b>two</b> timers with the same duration: {@code HttpRequest.timeout} (JDK, headers
 * only) and {@code exchange.get(requestTimeout)} (the one deadline). Whichever fires first decides the message:
 * {@code "GET … did not complete within PT…"} or {@code "GET … failed: java.net.http.HttpTimeoutException: request
 * timed out"}. The probe test asserts the first text with a 60 ms deadline; under parallel load the loopback server
 * thread writes the headers later than 60 ms, the JDK timer wins and the assertion fails. Measured without load and
 * a server that never answers: 48 x "did not complete within", 152 x "HttpTimeoutException" out of 200.
 *
 * <p>Expected: one deadline gives one, deterministic outcome (e.g. map {@code HttpTimeoutException} to the same
 * message, or give {@code HttpRequest.timeout} a value larger than the deadline). For the probe test: assert the
 * exception type, not the message text.
 */
class TimeoutMessageRaceAdversaryTest {

    @Test
    void aStalledExchangeAlwaysReportsTheSameDeadlineMessage() throws Exception {
        List<Socket> held = Collections.synchronizedList(new ArrayList<>());
        try (ServerSocket server = new ServerSocket(0, 512, InetAddress.getLoopbackAddress())) {
            Thread acceptor = new Thread(() -> {
                while (!server.isClosed()) {
                    try {
                        held.add(server.accept()); // never answers: no headers
                    } catch (Exception e) {
                        return;
                    }
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
            URI uri = URI.create("http://127.0.0.1:" + server.getLocalPort() + "/MOSMIX_L_LATEST_Q246.kmz");
            Map<String, Integer> kinds = new TreeMap<>();
            try (OutboundHttpFetcher fetcher = LoopbackFetchers.create(Duration.ofSeconds(1), Duration.ofMillis(60), 1 << 20)) {
                for (int i = 0; i < 50; i++) {
                    try {
                        fetcher.fetch(uri, CacheValidators.NONE);
                    } catch (FetchException e) {
                        String kind = e.getMessage().contains("did not complete within") ? "deadline"
                                : e.getMessage().contains("HttpTimeoutException") ? "jdk-header-timeout" : e.getMessage();
                        kinds.merge(kind, 1, Integer::sum);
                    }
                }
            }
            assertThat(kinds.keySet()).as("outcomes of 50 identical stalled exchanges: %s", kinds)
                    .containsExactly("deadline");
        } finally {
            for (Socket s : held) {
                s.close();
            }
        }
    }
}
