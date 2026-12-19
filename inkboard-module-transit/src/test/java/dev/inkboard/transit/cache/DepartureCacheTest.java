package dev.inkboard.transit.cache;

import dev.inkboard.transit.TestSupport.MutableClock;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class DepartureCacheTest {

    static final Instant T0 = Instant.parse("2026-12-07T05:30:00Z");

    final MutableClock clock = new MutableClock(T0);

    /** Provider whose answer is controlled by the test; counts calls. */
    static final class ScriptedProvider implements DepartureProvider {
        final AtomicInteger calls = new AtomicInteger();
        volatile Supplier<List<Departure>> answer;

        ScriptedProvider(Supplier<List<Departure>> answer) {
            this.answer = answer;
        }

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
            return answer.get();
        }
    }

    static List<Departure> one(String line) {
        return List.of(Departure.builder().plannedTime(T0.plusSeconds(600)).lineNumber(line).build());
    }

    static Supplier<List<Departure>> failing(Kind kind) {
        return () -> {
            throw new TransitProviderException(kind, "down");
        };
    }

    /** Direct executor: a due refresh runs inline, so results are deterministic. */
    DepartureCache cache() {
        return cache(Runnable::run, Duration.ofMillis(200), Duration.ofSeconds(15), 64);
    }

    DepartureCache cache(Executor executor, Duration grace, Duration wait, int maxEntries) {
        return new DepartureCache(clock, Duration.ofSeconds(60), Duration.ofMinutes(30),
                new RateLimiters(clock, 100, 100, Duration.ofMinutes(1)), 40, executor, grace, wait, maxEntries);
    }

    @Test
    void servesFromCacheWithinTtl() {
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        DepartureCache cache = cache();

        DepartureSnapshot first = cache.get(p, "de:08125:1438");
        clock.advance(Duration.ofSeconds(59));
        DepartureSnapshot second = cache.get(p, "de:08125:1438");

        assertThat(p.calls).hasValue(1);
        assertThat(first.departures()).hasSize(1);
        assertThat(first.stale()).isFalse();
        assertThat(first.error()).isNull();
        assertThat(first.age()).isZero();
        assertThat(second.age()).isEqualTo(Duration.ofSeconds(59));
        assertThat(second.fetchedAt()).isEqualTo(T0);

        clock.advance(Duration.ofSeconds(1));
        cache.get(p, "de:08125:1438");
        assertThat(p.calls).hasValue(2);
    }

    @Test
    void stopsAndProvidersAreSeparateKeys() {
        ScriptedProvider p = new ScriptedProvider(() -> one("664"));
        DepartureCache cache = cache();
        cache.get(p, "de:08125:1438");
        cache.get(p, "de:08125:562");
        assertThat(p.calls).hasValue(2);
        assertThat(cache.size()).isEqualTo(2);
    }

    @Test
    void staleOnErrorKeepsTheLastGoodDataWithItsAge() {
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        DepartureCache cache = cache();
        cache.get(p, "s");

        p.answer = failing(Kind.NETWORK);
        clock.advance(Duration.ofSeconds(61));
        DepartureSnapshot stale = cache.get(p, "s");

        assertThat(stale.stale()).isTrue();
        assertThat(stale.hasData()).isTrue();
        assertThat(stale.failed()).isFalse();
        assertThat(stale.departures()).extracting(Departure::lineNumber).containsExactly("MEX12");
        assertThat(stale.age()).isEqualTo(Duration.ofSeconds(61));
        assertThat(stale.error().kind()).isEqualTo(Kind.NETWORK);

        // the failure is not retried before the TTL is over
        clock.advance(Duration.ofSeconds(30));
        assertThat(cache.get(p, "s").age()).isEqualTo(Duration.ofSeconds(91));
        assertThat(p.calls).hasValue(2);

        // recovery
        p.answer = () -> one("MEX18");
        clock.advance(Duration.ofSeconds(30));
        DepartureSnapshot fresh = cache.get(p, "s");
        assertThat(fresh.stale()).isFalse();
        assertThat(fresh.error()).isNull();
        assertThat(fresh.departures()).extracting(Departure::lineNumber).containsExactly("MEX18");
    }

    @Test
    void staleDataIsDroppedAfterMaxStaleAge() {
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        DepartureCache cache = cache();
        cache.get(p, "s");
        p.answer = failing(Kind.HTTP_STATUS);
        clock.advance(Duration.ofMinutes(31));

        DepartureSnapshot s = cache.get(p, "s");

        assertThat(s.failed()).isTrue();
        assertThat(s.departures()).isEmpty();
        assertThat(s.age()).isNull();
        assertThat(s.error().kind()).isEqualTo(Kind.HTTP_STATUS);
    }

    @Test
    void errorWithoutPreviousDataIsAFailedSnapshotNotAnException() {
        ScriptedProvider p = new ScriptedProvider(failing(Kind.UNKNOWN_STOP));
        DepartureSnapshot s = cache().get(p, "s");
        assertThat(s.failed()).isTrue();
        assertThat(s.hasData()).isFalse();
        assertThat(s.error().kind()).isEqualTo(Kind.UNKNOWN_STOP);
    }

    @Test
    void perStopErrorsBackOffTheProviderOnlyWhenEveryRecentStopFailsOrTheAnswerIsNotTheProvidersFormat() {
        DepartureCache cache = cache();
        // a whole-server EFA error, answered per stop: alone it is per stop, with the second stop failing too
        // the provider backs off
        ScriptedProvider down = new ScriptedProvider(failing(Kind.PROVIDER_ERROR));
        cache.get(down, "a");
        assertThat(cache.backoff(down.id())).as("one failing stop alone").isEmpty();
        cache.get(down, "b");
        assertThat(cache.backoff(down.id())).as("every recently asked stop fails").isPresent();

        // a healthy stop next to a failing one: no backoff
        DepartureCache mixed = cache();
        mixed.get(new ScriptedProvider(() -> one("MEX12")), "ok");
        mixed.get(new ScriptedProvider(failing(Kind.UNKNOWN_STOP)), "typo");
        assertThat(mixed.backoff(down.id())).isEmpty();

        // not the provider's format at all (HTML maintenance page with status 200): provider-wide at once
        DepartureCache html = cache();
        ScriptedProvider maintenance = new ScriptedProvider(() -> {
            dev.inkboard.transit.provider.JsonValues.parseObject("<html>Wartungsarbeiten</html>");
            return List.of();
        });
        assertThat(html.get(maintenance, "a").error().kind()).isEqualTo(Kind.PARSE);
        assertThat(html.backoff(maintenance.id())).isPresent();
    }

    @Test
    void unexpectedRuntimeExceptionsAreWrapped() {
        ScriptedProvider p = new ScriptedProvider(() -> {
            throw new IllegalStateException("bug with secret-value inside");
        });
        DepartureSnapshot s = cache().get(p, "s");
        assertThat(s.error().kind()).isEqualTo(Kind.PROVIDER_ERROR);
        // class name only, no message and no cause: the message of an unexpected exception may carry request data
        assertThat(s.error().getMessage()).contains("IllegalStateException").doesNotContain("secret-value");
        assertThat(s.error()).hasNoCause();
    }

    @Test
    void rateLimitRejectsWithoutCallingTheProviderAndKeepsStaleData() {
        DepartureCache cache = new DepartureCache(clock, Duration.ofSeconds(60), Duration.ofMinutes(30),
                new RateLimiters(clock, 2, 1, Duration.ofMinutes(5)), 40, Runnable::run, Duration.ZERO,
                Duration.ofSeconds(1), 64);
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));

        cache.get(p, "a");
        cache.get(p, "b");
        DepartureSnapshot limited = cache.get(p, "c");
        assertThat(p.calls).hasValue(2);
        assertThat(limited.error().kind()).isEqualTo(Kind.RATE_LIMITED);
        assertThat(cache.lastAttempt(p.id(), "c")).as("no request made: nothing recorded").isEmpty();

        clock.advance(Duration.ofSeconds(61));
        DepartureSnapshot a = cache.get(p, "a");
        assertThat(p.calls).as("still no token").hasValue(2);
        // the refusal made no request, so it is no failed fetch: the data is shown as it is (61 s old), unmarked
        assertThat(a.stale()).isFalse();
        assertThat(a.error()).isNull();
        assertThat(a.age()).isEqualTo(Duration.ofSeconds(61));
        assertThat(a.departures()).hasSize(1);
        assertThat(cache.lastAttempt(p.id(), "a")).hasValue(clock.instant().minusSeconds(61));

        clock.advance(Duration.ofMinutes(5));
        assertThat(cache.get(p, "a").stale()).isFalse();
        assertThat(p.calls).hasValue(3);
    }

    @Test
    @Timeout(10)
    void concurrentCallersShareOneFetch() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ScriptedProvider p = new ScriptedProvider(() -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return one("MEX12");
        });
        // virtual-thread refreshes; on a cold cache get() waits for the one running fetch
        DepartureCache cache = new DepartureCache(clock, Duration.ofSeconds(60), Duration.ofMinutes(30),
                new RateLimiters(clock, 100, 100, Duration.ofMinutes(1)), 40);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<DepartureSnapshot>> results = new ArrayList<>();
            results.add(pool.submit(() -> cache.get(p, "s")));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            for (int i = 1; i < threads; i++) {
                results.add(pool.submit(() -> cache.get(p, "s")));
            }
            Thread.sleep(100); // let the others reach the in-flight future
            release.countDown();
            for (Future<DepartureSnapshot> f : results) {
                assertThat(f.get(5, TimeUnit.SECONDS).departures()).hasSize(1);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(p.calls).hasValue(1);
    }

    @Test
    @Timeout(10)
    void getWithKnownDataWaitsAtMostTheGraceAndSnapshotNotAtAll() throws Exception {
        DepartureCache cache = cache(DepartureCache.VIRTUAL_THREADS, Duration.ofMillis(100), Duration.ofSeconds(5),
                64);
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        assertThat(cache.get(p, "s").hasData()).isTrue();
        clock.advance(Duration.ofSeconds(61));

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        p.answer = () -> {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return one("MEX18");
        };
        try {
            long start = System.nanoTime();
            DepartureSnapshot render = cache.snapshot(p, "s");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(100));
            assertThat(render.refreshing()).isTrue();
            assertThat(render.stale()).as("not an error, just old").isFalse();
            assertThat(render.age()).isEqualTo(Duration.ofSeconds(61));
            assertThat(render.departures()).extracting(Departure::lineNumber).containsExactly("MEX12");
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(cache.isRefreshing("efa-bw", "s")).isTrue();

            start = System.nanoTime();
            DepartureSnapshot waiter = cache.get(p, "s");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
            assertThat(waiter.refreshing()).isTrue();
            assertThat(waiter.departures()).extracting(Departure::lineNumber).containsExactly("MEX12");
        } finally {
            release.countDown();
        }
        for (int i = 0; i < 100 && cache.isRefreshing("efa-bw", "s"); i++) {
            Thread.sleep(20);
        }
        DepartureSnapshot after = cache.snapshot(p, "s");
        assertThat(after.departures()).extracting(Departure::lineNumber).containsExactly("MEX18");
        assertThat(after.refreshing()).isFalse();
        assertThat(p.calls).as("single flight").hasValue(2);
    }

    @Test
    void coldSnapshotIsLoadingAndStartsExactlyOneRefresh() {
        ArrayDeque<Runnable> queued = new ArrayDeque<>();
        DepartureCache cache = cache(queued::add, Duration.ZERO, Duration.ofSeconds(1), 64);
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        DepartureSnapshot cold = cache.snapshot(p, "s");
        assertThat(cold.loading()).isTrue();
        assertThat(cold.failed()).isFalse();
        assertThat(cold.refreshing()).isTrue();
        cache.snapshot(p, "s");
        assertThat(queued).hasSize(1);
        assertThat(p.calls).hasValue(0);
        queued.poll().run();
        DepartureSnapshot warm = cache.snapshot(p, "s");
        assertThat(warm.hasData()).isTrue();
        assertThat(warm.refreshing()).isFalse();
        assertThat(queued).isEmpty();
    }

    @Test
    @Timeout(10)
    void coldGetGivesUpAfterTheWaitTimeout() throws Exception {
        DepartureCache cache = cache(DepartureCache.VIRTUAL_THREADS, Duration.ZERO, Duration.ofMillis(200), 64);
        CountDownLatch release = new CountDownLatch(1);
        ScriptedProvider p = new ScriptedProvider(() -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return one("MEX12");
        });
        try {
            DepartureSnapshot waiter = cache.get(p, "s");
            assertThat(waiter.failed()).isTrue();
            assertThat(waiter.refreshing()).isTrue();
            assertThat(waiter.error().getMessage()).contains("still running");
        } finally {
            release.countDown();
        }
    }

    @Test
    void fetchNowBlockingIgnoresTheTtl() {
        DepartureCache cache = cache();
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        cache.get(p, "s");
        p.answer = () -> one("MEX18");
        clock.advance(Duration.ofSeconds(5));
        assertThat(cache.get(p, "s").departures()).extracting(Departure::lineNumber).containsExactly("MEX12");
        DepartureSnapshot now = cache.fetchNowBlocking(p, "s");
        assertThat(now.departures()).extracting(Departure::lineNumber).containsExactly("MEX18");
        assertThat(p.calls).hasValue(2);
    }

    @Test
    void rejectedRefreshIsRecordedAsFailedAttempt() {
        DepartureCache cache = cache(r -> {
            throw new RejectedExecutionException("shutdown");
        }, Duration.ZERO, Duration.ofSeconds(1), 64);
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        DepartureSnapshot s = cache.snapshot(p, "s");
        assertThat(s.failed()).isTrue();
        assertThat(s.refreshing()).isFalse();
        assertThat(s.error().kind()).isEqualTo(Kind.PROVIDER_ERROR);
        assertThat(p.calls).hasValue(0);
    }

    @Test
    void entriesAreCappedEvictingTheLeastRecentlyAttempted() {
        DepartureCache cache = new DepartureCache(clock, Duration.ofSeconds(60), Duration.ofMinutes(30),
                new RateLimiters(clock, 100, 100, Duration.ofMinutes(1)), 40, Runnable::run, Duration.ZERO,
                Duration.ofSeconds(1), 3);
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        for (String stop : List.of("a", "b", "c", "d", "e")) {
            cache.get(p, stop);
            clock.advance(Duration.ofSeconds(1));
        }
        assertThat(cache.size()).isEqualTo(3);
        int before = p.calls.get();
        cache.get(p, "e");
        cache.get(p, "c");
        assertThat(p.calls).as("newest entries are kept").hasValue(before);
        cache.get(p, "a");
        assertThat(p.calls).as("oldest entry was evicted").hasValue(before + 1);
        assertThat(cache.size()).isEqualTo(3);
    }

    @Test
    void prefetchOncePerTtlKeepsRenderedDataWithinOneTtl() {
        ArrayDeque<Runnable> queued = new ArrayDeque<>();
        DepartureCache cache = cache(queued::add, Duration.ZERO, Duration.ofSeconds(15), 64);
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        Duration worst = Duration.ZERO;
        // scheduler tick every 30 s (runs the prefetch it started at once), Kindle render every 3 min
        // renders fall just before a scheduler tick (worst case for the age)
        for (int second = 0; second <= 30 * 60; second += 10) {
            if (second % 30 == 0 && cache.prefetch(p, "s")) {
                assertThat(queued).hasSize(1);
                queued.poll().run();
            }
            if (second % 180 == 170) {
                DepartureSnapshot render = cache.snapshot(p, "s");
                assertThat(render.hasData()).isTrue();
                worst = render.age().compareTo(worst) > 0 ? render.age() : worst;
                assertThat(queued).as("render found data within the TTL, started nothing").isEmpty();
            }
            clock.advance(Duration.ofSeconds(10));
        }
        assertThat(worst).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(60));
        assertThat(p.calls.get()).as("one request per TTL (every second 30 s tick), not per tick").isEqualTo(31);
        assertThat(cache.prefetch(p, "s")).as("refreshed just now: nothing to do").isFalse();
        clock.advance(Duration.ofSeconds(34)); // the loop ended 10 s after the last tick: now 44 s old
        assertThat(cache.prefetch(p, "s")).as("less than 3/4 TTL old").isFalse();
        clock.advance(Duration.ofSeconds(1));
        assertThat(cache.prefetch(p, "s")).isTrue();
        assertThat(cache.prefetch(p, "s")).as("single flight").isFalse();
    }

    @Test
    void storeNeverEvictsTheEntryItJustStored() {
        DepartureCache cache = cache(Runnable::run, Duration.ZERO, Duration.ofSeconds(1), 1);
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        cache.snapshot(p, "a");
        clock.advance(Duration.ofSeconds(1));
        // "b" is attempted later than "a" but equal timestamps must not matter either
        cache.snapshot(p, "b");
        assertThat(cache.size()).isEqualTo(1);
        assertThat(cache.snapshot(p, "b").hasData()).isTrue();
        assertThat(p.calls).hasValue(2);

        clock.set(T0.minusSeconds(600)); // clock stepped back: "c" is now the oldest attempt
        cache.snapshot(p, "c");
        assertThat(cache.snapshot(p, "c").hasData()).as("kept although its attempt time is the oldest").isTrue();
        assertThat(cache.size()).isEqualTo(1);
    }

    @Test
    void anyExecutorFailureIsARejectionAndDoesNotWedgeTheKey() {
        AtomicInteger submits = new AtomicInteger();
        DepartureCache cache = cache(r -> {
            if (submits.getAndIncrement() == 0) {
                throw new IllegalStateException("context not active");
            }
            r.run();
        }, Duration.ZERO, Duration.ofSeconds(1), 64);
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        DepartureSnapshot s = cache.snapshot(p, "s");
        assertThat(s.failed()).isTrue();
        assertThat(s.refreshing()).isFalse();
        assertThat(s.error().getMessage()).contains("IllegalStateException");
        assertThat(cache.isRefreshing("efa-bw", "s")).isFalse();
        clock.advance(Duration.ofSeconds(60));
        assertThat(cache.snapshot(p, "s").hasData()).isTrue();
    }

    @Test
    void errorsFromTheProviderAreFailedAttempts() {
        ScriptedProvider p = new ScriptedProvider(() -> {
            throw new NoClassDefFoundError("x/Y");
        });
        DepartureCache cache = cache();
        DepartureSnapshot s = cache.snapshot(p, "s");
        assertThat(s.failed()).isTrue();
        assertThat(s.error().getMessage()).contains("NoClassDefFoundError");
        clock.advance(Duration.ofSeconds(59));
        cache.snapshot(p, "s");
        assertThat(p.calls).as("TTL limits retries").hasValue(1);
    }

    @Test
    @Timeout(10)
    void aHungColdRefreshEndsAsAnErrorAndMayBeRetried() {
        CountDownLatch release = new CountDownLatch(1);
        ScriptedProvider p = new ScriptedProvider(() -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return one("LATE");
        });
        DepartureCache cache = cache(DepartureCache.VIRTUAL_THREADS, Duration.ZERO, Duration.ofSeconds(15), 64);
        try {
            assertThat(cache.snapshot(p, "s").loading()).isTrue();
            clock.advance(Duration.ofSeconds(16));
            DepartureSnapshot s = cache.snapshot(p, "s");
            assertThat(s.loading()).as("not loading forever").isFalse();
            assertThat(s.failed()).isTrue();
            assertThat(s.error().getMessage()).contains("did not finish");
            assertThat(s.refreshing()).isFalse();

            p.answer = () -> one("MEX12");
            clock.advance(Duration.ofSeconds(60));
            cache.get(p, "s"); // new refresh allowed after the TTL
        } finally {
            release.countDown();
        }
        assertThat(cache.get(p, "s").departures()).extracting(Departure::lineNumber)
                .as("late result of the abandoned refresh is discarded").containsExactly("MEX12");
    }

    @Test
    void pruneRemovesIdleEntries() {
        ScriptedProvider p = new ScriptedProvider(() -> one("MEX12"));
        DepartureCache cache = cache();
        cache.get(p, "a");
        clock.advance(Duration.ofHours(2));
        cache.get(p, "b");
        cache.prune(Duration.ofHours(1));
        assertThat(cache.size()).isEqualTo(1);
    }

    @Test
    void tokenBucket() {
        TokenBucket bucket = new TokenBucket(2, 1, Duration.ofSeconds(10), clock);
        assertThat(bucket.tryAcquire()).isTrue();
        assertThat(bucket.tryAcquire()).isTrue();
        assertThat(bucket.tryAcquire()).isFalse();
        clock.advance(Duration.ofSeconds(5));
        assertThat(bucket.tryAcquire()).as("half a token").isFalse();
        clock.advance(Duration.ofSeconds(5));
        assertThat(bucket.tryAcquire()).isTrue();
        clock.advance(Duration.ofHours(1));
        assertThat(bucket.available()).as("capped at capacity").isEqualTo(2);
        assertThat(bucket.tryAcquire()).isTrue();
        assertThat(bucket.tryAcquire()).isTrue();
        assertThat(bucket.available()).isZero();
    }

    @Test
    void backwardStepsAreCreditedAtMostOncePerRefillPeriodOfMonotonicTime() {
        AtomicLong mono = new AtomicLong(1_000_000_000L);
        TokenBucket bucket = new TokenBucket(2, 1, Duration.ofSeconds(10), clock, mono::get);
        assertThat(bucket.tryAcquire()).isTrue();
        assertThat(bucket.tryAcquire()).isTrue();

        clock.set(T0.minusSeconds(3600));
        assertThat(bucket.available()).as("first step back: one full bucket").isEqualTo(2);
        assertThat(bucket.tryAcquire()).isTrue();
        assertThat(bucket.tryAcquire()).isTrue();

        mono.addAndGet(Duration.ofSeconds(9).toNanos());
        clock.advance(Duration.ofMillis(-1));
        assertThat(bucket.available()).as("second step within the period: re-anchor, no tokens").isZero();
        clock.advance(Duration.ofSeconds(10));
        assertThat(bucket.available()).as("refill continues from the new anchor").isEqualTo(1);

        mono.addAndGet(Duration.ofSeconds(1).toNanos());
        clock.advance(Duration.ofSeconds(-30));
        assertThat(bucket.available()).as("a period of real time later: credited again").isEqualTo(2);
    }
}
