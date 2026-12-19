package dev.inkboard.transit.adversary;

import dev.inkboard.transit.TestSupport.MutableClock;
import dev.inkboard.transit.cache.DepartureCache;
import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.cache.RateLimiters;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.DepartureProvider;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Project rule (mandatory): "Rendering never waits for the network.
 * Caches return the last known state immediately". {@link DepartureCache} has only {@code get()}, and once the TTL
 * has run out every {@code get()} either fetches on the caller's thread (up to the 10 s HTTP deadline) or, as a
 * single-flight waiter, blocks up to {@code waitTimeout} (15 s), although the last known departures are in memory.
 * A render path has no way to read the last known state without waiting for the network.
 *
 * <p>Expected: a caller with last known data gets it (marked stale / refreshing) immediately, while the refresh
 * runs elsewhere (background, or only the scheduler thread waits).
 */
class RenderWaitsForNetworkAdversaryTest {

    static final Instant T0 = Instant.parse("2026-12-07T05:30:00Z");

    /** Answers instantly once, then hangs (slow provider) until released. */
    static final class HangingProvider implements DepartureProvider {
        final AtomicBoolean hang = new AtomicBoolean();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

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
            if (hang.get()) {
                entered.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return List.of(Departure.builder().plannedTime(from.plusSeconds(600)).lineNumber("MEX12").build());
        }
    }

    private final MutableClock clock = new MutableClock(T0);
    private final DepartureCache cache = new DepartureCache(clock, Duration.ofSeconds(60), Duration.ofHours(2),
            new RateLimiters(clock, 100, 100, Duration.ofMinutes(1)), 40);

    @Test
    void secondRendererWithLastKnownDataMustNotWaitForTheRunningFetch() throws Exception {
        HangingProvider provider = new HangingProvider();
        assertThat(cache.get(provider, "de:08125:1438").hasData()).isTrue();
        clock.advance(Duration.ofSeconds(61));
        provider.hang.set(true);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            pool.submit(() -> cache.get(provider, "de:08125:1438")); // refresh in progress, provider hangs
            assertThat(provider.entered.await(5, TimeUnit.SECONDS)).isTrue();

            long start = System.nanoTime();
            Future<DepartureSnapshot> render = pool.submit(() -> cache.get(provider, "de:08125:1438"));
            DepartureSnapshot snap;
            try {
                snap = render.get(5, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                snap = null;
            } finally {
                provider.release.countDown();
            }
            Duration took = Duration.ofNanos(System.nanoTime() - start);
            assertThat(snap).as("render call still blocked after 5 s although data is in memory").isNotNull();
            assertThat(snap.hasData()).isTrue();
            assertThat(took).as("last known state must come back immediately").isLessThan(Duration.ofSeconds(1));
        }
    }

    @Test
    void rendererThatTriggersTheRefreshMustNotWaitForTheNetworkEither() throws Exception {
        HangingProvider provider = new HangingProvider();
        assertThat(cache.get(provider, "de:08125:1438").hasData()).isTrue();
        clock.advance(Duration.ofSeconds(61));
        provider.hang.set(true);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            long start = System.nanoTime();
            Future<DepartureSnapshot> render = pool.submit(() -> cache.get(provider, "de:08125:1438"));
            DepartureSnapshot snap;
            try {
                snap = render.get(3, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                snap = null;
            } finally {
                provider.release.countDown();
            }
            assertThat(snap).as("get() blocks on the provider although the last known state is in memory")
                    .isNotNull();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
        }
    }
}
