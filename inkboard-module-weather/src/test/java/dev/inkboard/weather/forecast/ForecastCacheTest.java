package dev.inkboard.weather.forecast;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Future;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.CountDownLatch;
import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.MutableClock;
import dev.inkboard.weather.TestFixtures;
import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.station.Station;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ForecastCacheTest {

    @TempDir
    Path dir;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-06T10:20:00Z"));
    private final Station q246 = TestFixtures.q246();
    private final List<Instant> calls = new ArrayList<>();
    private boolean online = true;

    /** Fake source: returns the fixture with fetchedAt = now while online, fails otherwise. */
    private final ForecastSource source = (station, previous) -> {
        calls.add(clock.instant());
        if (!online) {
            throw new FetchException("connect timed out", -1);
        }
        return new CachedForecast(TestFixtures.q246Forecast().withFetchedAt(clock.instant()), CacheValidators.NONE);
    };

    @Test
    void missingBeforeTheFirstFetch() {
        ForecastCache cache = new ForecastCache(source, new ForecastStore(dir), RefreshPolicy.defaults(), clock);

        ForecastSnapshot snapshot = cache.snapshot(q246);

        assertThat(snapshot.status()).isEqualTo(ForecastSnapshot.Status.MISSING);
        assertThat(snapshot.hasData()).isFalse();
        assertThat(snapshot.age()).isNull();
        assertThat(calls).isEmpty();
        assertThat(cache.refreshDue(q246)).isTrue();
    }

    @Test
    void refreshIfDueFetchesOnlyWhenDue() {
        ForecastCache cache = new ForecastCache(source, new ForecastStore(dir), RefreshPolicy.defaults(), clock);

        ForecastSnapshot first = cache.refreshIfDue(q246);
        assertThat(first.status()).isEqualTo(ForecastSnapshot.Status.FRESH);
        assertThat(first.age()).isEqualTo(Duration.ZERO);

        clock.advance(Duration.ofMinutes(59));
        assertThat(cache.refreshIfDue(q246).age()).isEqualTo(Duration.ofMinutes(59));
        assertThat(calls).hasSize(1);

        clock.advance(Duration.ofMinutes(1));
        assertThat(cache.refreshIfDue(q246).age()).isZero();
        assertThat(calls).hasSize(2);
    }

    @Test
    void offlineKeepsTheOldDataAndMarksItStaleWithItsAge() {
        ForecastCache cache = new ForecastCache(source, new ForecastStore(dir), RefreshPolicy.defaults(), clock);
        cache.refresh(q246);
        Instant fetchedAt = clock.instant();

        online = false;
        clock.advance(Duration.ofHours(1));
        ForecastSnapshot snapshot = cache.refreshIfDue(q246);

        assertThat(snapshot.status()).isEqualTo(ForecastSnapshot.Status.STALE);
        assertThat(snapshot.isStale()).isTrue();
        assertThat(snapshot.forecast()).get().extracting(Forecast::fetchedAt).isEqualTo(fetchedAt);
        assertThat(snapshot.forecast().orElseThrow().steps()).hasSize(247);
        assertThat(snapshot.age()).isEqualTo(Duration.ofHours(1));
        assertThat(snapshot.lastError()).contains("connect timed out");
        assertThat(snapshot.lastAttempt()).isEqualTo(clock.instant());

        // retry after 15 minutes, not earlier
        clock.advance(Duration.ofMinutes(10));
        cache.refreshIfDue(q246);
        assertThat(calls).hasSize(2);
        clock.advance(Duration.ofMinutes(5));
        assertThat(cache.refreshIfDue(q246).age()).isEqualTo(Duration.ofMinutes(75));
        assertThat(calls).hasSize(3);

        // back online: fresh again
        online = true;
        clock.advance(Duration.ofMinutes(15));
        ForecastSnapshot recovered = cache.refreshIfDue(q246);
        assertThat(recovered.status()).isEqualTo(ForecastSnapshot.Status.FRESH);
        assertThat(recovered.lastError()).isNull();
        assertThat(recovered.age()).isZero();
    }

    @Test
    void offlineWithoutAnyDataIsMissingWithTheError() {
        online = false;
        ForecastCache cache = new ForecastCache(source, null, RefreshPolicy.defaults(), clock);

        ForecastSnapshot snapshot = cache.refreshIfDue(q246);

        assertThat(snapshot.status()).isEqualTo(ForecastSnapshot.Status.MISSING);
        assertThat(snapshot.lastError()).contains("connect timed out");
    }

    @Test
    void oldDataBecomesStaleEvenWithoutAFailedAttempt() {
        ForecastCache cache = new ForecastCache(source, null, RefreshPolicy.defaults(), clock);
        cache.refresh(q246);

        clock.advance(Duration.ofHours(3).plusMinutes(1));

        ForecastSnapshot snapshot = cache.snapshot(q246);
        assertThat(snapshot.status()).isEqualTo(ForecastSnapshot.Status.STALE);
        assertThat(snapshot.lastError()).isNull();
    }

    @Test
    void sourceExceptionsOfAnyKindNeverEscape() {
        ForecastSource broken = (station, previous) -> {
            throw new IllegalStateException("bug in parser");
        };
        ForecastCache cache = new ForecastCache(broken, null, RefreshPolicy.defaults(), clock);

        assertThat(cache.refresh(q246).lastError()).isEqualTo("bug in parser");
        ForecastSource nullSource = (station, previous) -> null;
        assertThat(new ForecastCache(nullSource, null, RefreshPolicy.defaults(), clock).refresh(q246).status())
                .isEqualTo(ForecastSnapshot.Status.MISSING);
    }

    @Test
    void persistsToTheStoreAndSurvivesARestart() {
        ForecastCache cache = new ForecastCache(source, new ForecastStore(dir), RefreshPolicy.defaults(), clock);
        cache.refresh(q246);
        assertThat(Files.exists(new ForecastStore(dir).fileFor("Q246"))).isTrue();

        // "restart" two hours later while offline
        online = false;
        clock.advance(Duration.ofHours(2));
        ForecastCache restarted = new ForecastCache(source, new ForecastStore(dir), RefreshPolicy.defaults(), clock);

        ForecastSnapshot loaded = restarted.snapshot(q246);
        assertThat(loaded.status()).isEqualTo(ForecastSnapshot.Status.FRESH);
        assertThat(loaded.age()).isEqualTo(Duration.ofHours(2));
        assertThat(restarted.refreshDue(q246)).isTrue();

        ForecastSnapshot afterFailure = restarted.refreshIfDue(q246);
        assertThat(afterFailure.status()).isEqualTo(ForecastSnapshot.Status.STALE);
        assertThat(afterFailure.forecast()).isPresent();
    }

    @Test
    void storeFailureDoesNotLoseTheFetchedData() throws IOException {
        Path notADirectory = dir.resolve("file");
        Files.writeString(notADirectory, "x");
        ForecastCache cache = new ForecastCache(source, new ForecastStore(notADirectory), RefreshPolicy.defaults(), clock);

        assertThat(cache.refresh(q246).status()).isEqualTo(ForecastSnapshot.Status.FRESH);
    }

    @Test
    void refreshIsSingleFlightAndSnapshotNeverWaits() throws Exception {
        ForecastCache cache = new ForecastCache(source, null, RefreshPolicy.defaults(), clock);
        cache.refresh(q246);
        Instant firstFetch = clock.instant();
        clock.advance(Duration.ofHours(2));

        CountDownLatch inFetch = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger fetches = new AtomicInteger();
        ForecastSource slow = (station, previous) -> {
            fetches.incrementAndGet();
            inFetch.countDown();
            awaitQuietly(release);
            return new CachedForecast(TestFixtures.q246Forecast().withFetchedAt(clock.instant()), CacheValidators.NONE);
        };
        ForecastCache slowCache = new ForecastCache(slow, null, RefreshPolicy.defaults(), clock);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            Future<ForecastSnapshot> first = pool.submit(() -> slowCache.refresh(q246));
            assertThat(inFetch.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(slowCache.refreshInProgress(q246)).isTrue();

            // the scheduler and readers do not wait; a forced refresh waits at most FORCED_REFRESH_WAIT;
            // nobody starts a second fetch
            ForecastSnapshot third = pool.submit(() -> slowCache.refreshIfDue(q246)).get(500, TimeUnit.MILLISECONDS);
            ForecastSnapshot read = pool.submit(() -> slowCache.snapshot(q246)).get(500, TimeUnit.MILLISECONDS);
            ForecastSnapshot second = pool.submit(() -> slowCache.refresh(q246)).get(3, TimeUnit.SECONDS);
            assertThat(List.of(second, third, read)).allMatch(s -> s.status() == ForecastSnapshot.Status.MISSING)
                    .allMatch(ForecastSnapshot::refreshing);

            release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).status()).isEqualTo(ForecastSnapshot.Status.FRESH);
            assertThat(fetches).hasValue(1);
            assertThat(slowCache.refreshInProgress(q246)).isFalse();
            assertThat(slowCache.snapshot(q246).hasData()).isTrue();
            assertThat(slowCache.snapshot(q246).refreshing()).isFalse();
            // the dropped forced refresh left a follow-up: due at once although the data is brand new
            assertThat(slowCache.refreshDue(q246)).isTrue();
            slowCache.refreshIfDue(q246);
            assertThat(fetches).hasValue(2);
            assertThat(slowCache.refreshDue(q246)).isFalse();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        // the other cache is unaffected
        assertThat(cache.snapshot(q246).forecast().orElseThrow().fetchedAt()).isEqualTo(firstFetch);
    }

    @Test
    void snapshotDuringARefreshReturnsTheOldForecast() throws Exception {
        CountDownLatch inFetch = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<Boolean> slowMode = new ArrayList<>(List.of(false));
        ForecastSource source2 = (station, previous) -> {
            if (slowMode.getFirst()) {
                inFetch.countDown();
                awaitQuietly(release);
                throw new FetchException("read timed out", -1);
            }
            return new CachedForecast(TestFixtures.q246Forecast().withFetchedAt(clock.instant()), CacheValidators.NONE);
        };
        ForecastCache cache = new ForecastCache(source2, null, RefreshPolicy.defaults(), clock);
        cache.refresh(q246);
        slowMode.set(0, true);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ForecastSnapshot> refreshing = pool.submit(() -> cache.refresh(q246));
            assertThat(inFetch.await(5, TimeUnit.SECONDS)).isTrue();

            ForecastSnapshot during = pool.submit(() -> cache.snapshot(q246)).get(1, TimeUnit.SECONDS);
            assertThat(during.status()).isEqualTo(ForecastSnapshot.Status.FRESH);
            assertThat(during.refreshing()).isTrue();
            assertThat(during.forecast()).isPresent();
            // a forced refresh that cannot run does not claim FRESH
            ForecastSnapshot forced = pool.submit(() -> cache.refresh(q246)).get(3, TimeUnit.SECONDS);
            assertThat(forced.status()).isEqualTo(ForecastSnapshot.Status.STALE);
            assertThat(forced.refreshing()).isTrue();
            assertThat(forced.forecast()).isPresent();

            release.countDown();
            assertThat(refreshing.get(5, TimeUnit.SECONDS).status()).isEqualTo(ForecastSnapshot.Status.STALE);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void forcedRefreshWaitsBrieflyAndThenFetchesItself() throws Exception {
        CountDownLatch inFetch = new CountDownLatch(1);
        AtomicInteger fetches = new AtomicInteger();
        ForecastSource source2 = (station, previous) -> {
            if (fetches.incrementAndGet() == 1) {
                inFetch.countDown();
                sleepQuietly(300);
            }
            return new CachedForecast(TestFixtures.q246Forecast().withFetchedAt(clock.instant()), CacheValidators.NONE);
        };
        ForecastCache cache = new ForecastCache(source2, null, RefreshPolicy.defaults(), clock);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ForecastSnapshot> scheduled = pool.submit(() -> cache.refreshIfDue(q246));
            assertThat(inFetch.await(5, TimeUnit.SECONDS)).isTrue();

            ForecastSnapshot forced = pool.submit(() -> cache.refresh(q246)).get(3, TimeUnit.SECONDS);

            assertThat(forced.status()).isEqualTo(ForecastSnapshot.Status.FRESH);
            assertThat(forced.refreshing()).isFalse();
            assertThat(fetches).hasValue(2);
            assertThat(scheduled.get(1, TimeUnit.SECONDS).hasData()).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void pendingFollowUpIgnoresTheRetryBackOffAfterAFailedRunningRefresh() throws Exception {
        CountDownLatch inFetch = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger fetches = new AtomicInteger();
        ForecastSource source2 = (station, previous) -> {
            int n = fetches.incrementAndGet();
            if (n == 2) {
                inFetch.countDown();
                awaitQuietly(release);
                throw new FetchException("did not complete within PT30S", -1);
            }
            return new CachedForecast(TestFixtures.q246Forecast().withFetchedAt(clock.instant()), CacheValidators.NONE);
        };
        ForecastCache cache = new ForecastCache(source2, null, RefreshPolicy.defaults(), clock);
        cache.refresh(q246);
        clock.advance(Duration.ofHours(1));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ForecastSnapshot> scheduled = pool.submit(() -> cache.refreshIfDue(q246));
            assertThat(inFetch.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(pool.submit(() -> cache.refresh(q246)).get(3, TimeUnit.SECONDS).refreshing()).isTrue();
            release.countDown();
            assertThat(scheduled.get(5, TimeUnit.SECONDS).status()).isEqualTo(ForecastSnapshot.Status.STALE);
            assertThat(fetches).hasValue(2);

            // without the follow-up the next attempt would be 15 minutes away
            assertThat(cache.refreshDue(q246)).isTrue();
            ForecastSnapshot next = cache.refreshIfDue(q246);
            assertThat(fetches).hasValue(3);
            assertThat(next.status()).isEqualTo(ForecastSnapshot.Status.FRESH);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
