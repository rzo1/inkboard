package dev.inkboard.transit.adversary;

import dev.inkboard.transit.TestSupport.MutableClock;
import dev.inkboard.transit.cache.DepartureCache;
import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.cache.RateLimiters;
import dev.inkboard.transit.cache.TokenBucket;
import dev.inkboard.transit.http.GuardedTransitHttpClient;
import dev.inkboard.transit.http.TestHttpClients;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.provider.efa.EfaConfig;
import dev.inkboard.transit.provider.efa.EfaProvider;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/** ADVERSARY [MINOR] findings; fixed in round 1, run by default since. */
class MinorFindingsAdversaryTest {

    static final Instant T0 = Instant.parse("2026-12-07T05:30:00Z");

    /**
     * A pasted API key with an inner line break is accepted by {@code EfaConfig} (only stripped at the edges). The
     * JDK rejects the header with {@code IllegalArgumentException: invalid header value: "<the key>"}, which the
     * cache wraps into "unexpected error in provider efa-bw: ..." - the key ends up in the snapshot error that the
     * widget error box and logs show. Expected: the config rejects control characters, or no message carries it.
     */
    @Test
    void malformedApiKeyMustNotLeakIntoTheErrorMessage() {
        String secret = "S3CR3T-KEY-abcdef";
        EfaConfig config = EfaConfig.efaBw("efa-bw").withApiKey("X-Api-Key", secret + "\r\nX-Injected: 1");
        try (GuardedTransitHttpClient http = TestHttpClients.defaults()) {
            EfaProvider provider = new EfaProvider(config, http);
            MutableClock clock = new MutableClock(T0);
            DepartureSnapshot s = DepartureCache.withDefaults(clock).get(provider, "de:08125:1438");
            assertThat(s.error()).isNotNull();
            assertThat(String.valueOf(s.error().getMessage()) + " " + s.error())
                    .as("error text shown in the widget / logs").doesNotContain(secret);
        }
    }

    /**
     * Wall clock steps back (manual correction, VM restore): the cache entry's attempt time is in the future, so the
     * entry counts as fresh until the clock has caught up (here 1 h), with age 0 and no stale marker. Expected: an
     * entry whose attempt lies in the future is treated as expired (or a monotonic source is used).
     */
    @Test
    void clockStepBackMustNotFreezeTheCache() {
        MutableClock clock = new MutableClock(T0);
        AtomicInteger calls = new AtomicInteger();
        DepartureProvider p = new DepartureProvider() {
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
                return List.of();
            }

            @Override
            public List<Departure> departures(String stopId, Instant from, int limit, DepartureFilter filters) {
                calls.incrementAndGet();
                return List.of(Departure.builder().plannedTime(from.plusSeconds(600)).lineNumber("MEX12").build());
            }
        };
        DepartureCache cache = new DepartureCache(clock, Duration.ofSeconds(60), Duration.ofHours(2),
                new RateLimiters(clock, 100, 100, Duration.ofMinutes(1)), 40);
        cache.get(p, "de:08125:1438");
        clock.set(T0.minus(Duration.ofHours(1)));
        clock.advance(Duration.ofMinutes(5));
        cache.get(p, "de:08125:1438");
        assertThat(calls).as("5 min after a 1 h clock step back the data must have been refetched").hasValue(2);
    }

    /** Same root cause in the token bucket: after a step back no token is refilled until the clock catches up. */
    @Test
    void clockStepBackMustNotStarveTheTokenBucket() {
        MutableClock clock = new MutableClock(T0);
        TokenBucket bucket = new TokenBucket(1, 1, Duration.ofMinutes(1), clock);
        assertThat(bucket.tryAcquire()).isTrue();
        clock.set(T0.minus(Duration.ofHours(1)));
        clock.advance(Duration.ofMinutes(5));
        assertThat(bucket.tryAcquire()).as("5 min of real time passed: a token must be available").isTrue();
    }

    /** A UTF-8 BOM in front of otherwise valid JSON (some proxies / IIS error pages) should not be a PARSE error. */
    @Test
    void utf8BomIsTolerated() {
        assertThatCode(() -> JsonValues.parseObject("﻿{\"stopEvents\":[]}")).doesNotThrowAnyException();
    }
}
