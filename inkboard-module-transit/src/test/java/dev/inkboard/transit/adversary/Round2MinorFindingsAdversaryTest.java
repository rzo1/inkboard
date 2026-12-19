package dev.inkboard.transit.adversary;

import dev.inkboard.transit.TestSupport.MutableClock;
import dev.inkboard.transit.cache.RateLimiters;
import dev.inkboard.transit.cache.StopSearchCache;
import dev.inkboard.transit.cache.TokenBucket;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.provider.efa.EfaResponseParser;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.inkboard.transit.TestSupport.fixture;
import static org.assertj.core.api.Assertions.assertThat;

/** ADVERSARY round 2 [MINOR] findings; fixed, run by default since. */
class Round2MinorFindingsAdversaryTest {

    static final Instant T0 = Instant.parse("2026-12-07T05:30:00Z");

    /**
     * [MINOR] TokenBucket refills to capacity on <em>every</em> backward step. A clock that jitters (VM time sync,
     * NTP step back and forth, two time sources) bypasses the rate limit completely: here 1 ms back, 1 ms forward,
     * 200 times inside one real second of wall time yields 200 tokens instead of capacity 6 (+ a fraction).
     * Expected: on a backward step just re-anchor {@code last = now} without adding tokens (neither starvation nor
     * burst), or use a monotonic source.
     */
    @Test
    void repeatedSmallBackwardStepsMustNotBypassTheRateLimit() {
        MutableClock clock = new MutableClock(T0);
        TokenBucket bucket = new TokenBucket(6, 6, Duration.ofMinutes(1), clock);
        int granted = 0;
        for (int i = 0; i < 200; i++) {
            clock.advance(i % 2 == 0 ? Duration.ofMillis(-1) : Duration.ofMillis(1));
            if (bucket.tryAcquire()) {
                granted++;
            }
        }
        assertThat(granted).as("tokens granted within ~0 s of clock time").isLessThanOrEqualTo(7);
    }

    /**
     * [MINOR] {@code viaAhead} trusts {@code transportation.description} to be written in travel direction. EFA
     * descriptions are line-level names (fixture: line 651 "Heilbronn - Flein - Talheim - Neckarwestheim (- Lauffen(N))
     * - Kirchheim" for departures to two different destinations). If a trip runs against the text, the stops
     * <em>behind</em> it become {@code via} and the via filter puts the bus into the wrong direction. Here: the 664
     * stop event of the real fixture, re-pointed to "Heilbronn Hauptbahnhof" with a line description
     * "Heilbronn - Lauffen - Brackenheim". Expected: {@code via} empty when the destination appears at or before the
     * current stop in the route text.
     */
    @Test
    void viaMustNotContainStopsBehindWhenTheRouteTextRunsAgainstTheTrip() {
        String json = fixture("efa/efa-bw-dm-variant-bus.json")
                .replace("Lauffen - Hausen - Meimsheim - Brackenheim", "Heilbronn - Lauffen - Brackenheim")
                .replace("\"Brackenheim ZOB\"", "\"Heilbronn Hauptbahnhof\"");
        Departure bus = EfaResponseParser.parseDepartures(JsonValues.parseObject(json), ZoneId.of("Europe/Berlin"))
                .getFirst();
        assertThat(bus.destination()).isEqualTo("Heilbronn Hauptbahnhof");
        DepartureFilter viaBrackenheim = new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of("Brackenheim"));
        assertThat(viaBrackenheim.matches(bus))
                .as("bus to Heilbronn on the 'via Brackenheim' board; via=" + bus.via())
                .isFalse();
    }

    /**
     * [MINOR] StopSearchCache has no single flight: identical concurrent queries (two phones, autocomplete races)
     * each make a provider request and each use a token. Expected: one request for identical in-flight queries.
     */
    @Test
    void identicalConcurrentStopSearchesMakeOneRequest() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch go = new CountDownLatch(1);
        DepartureProvider slow = new DepartureProvider() {
            @Override
            public String id() {
                return "efa-bw";
            }

            @Override
            public Attribution attribution() {
                return Attributions.EFA_BW;
            }

            @Override
            public List<Stop> searchStops(String query) {
                calls.incrementAndGet();
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return List.of();
            }

            @Override
            public List<Departure> departures(String stopId, Instant from, int limit, DepartureFilter filters) {
                return List.of();
            }
        };
        MutableClock clock = new MutableClock(T0);
        StopSearchCache cache = new StopSearchCache(clock, Duration.ofMinutes(10),
                new RateLimiters(clock, 100, 100, Duration.ofMinutes(1)), 200);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                fs.add(pool.submit(() -> {
                    go.await(5, TimeUnit.SECONDS);
                    return cache.search(slow, "Lauffen");
                }));
            }
            go.countDown();
            for (Future<?> f : fs) {
                f.get(10, TimeUnit.SECONDS);
            }
        }
        assertThat(calls.get()).as("provider requests for 8 identical concurrent queries").isEqualTo(1);
    }
}
