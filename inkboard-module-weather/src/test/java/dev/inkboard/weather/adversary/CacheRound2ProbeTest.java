package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.MutableClock;
import dev.inkboard.weather.TestFixtures;
import dev.inkboard.weather.forecast.CachedForecast;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastCache;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.ForecastSource;
import dev.inkboard.weather.forecast.RefreshPolicy;
import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.station.Station;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Adversary, M3 pre-work round 2: the lock-free {@link ForecastCache} from the callers' point of view. */
class CacheRound2ProbeTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-06T10:20:00Z"));
    private final Station q246 = TestFixtures.q246();
    private final Station frankfurt = new Station("10637", "FRANKFURT/MAIN", 50.05, 8.6, 111);

    private CachedForecast forecastFor(Station s) {
        Forecast f = TestFixtures.q246Forecast();
        return new CachedForecast(new Forecast(s, f.issueTime(), clock.instant(), f.steps()), CacheValidators.NONE);
    }

    /**
     * Regression guard (passes): a station change while the old station's refresh hangs must fetch the new
     * station at once and never hand out the old station's data.
     */
    @Test
    void stationChangeDuringAStalledRefreshFetchesTheNewStation() throws Exception {
        CountDownLatch inFetch = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ForecastSource source = (station, previous) -> {
            if (station.id().equals(q246.id())) {
                inFetch.countDown();
                await(release);
                throw new FetchException("stalled", -1);
            }
            return forecastFor(station);
        };
        ForecastCache cache = new ForecastCache(source, null, RefreshPolicy.defaults(), clock);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ForecastSnapshot> old = pool.submit(() -> cache.refresh(q246));
            assertThat(inFetch.await(5, TimeUnit.SECONDS)).isTrue();

            ForecastSnapshot now = pool.submit(() -> cache.refresh(frankfurt)).get(2, TimeUnit.SECONDS);
            assertThat(now.status()).isEqualTo(ForecastSnapshot.Status.FRESH);
            assertThat(now.forecast().orElseThrow().station().id()).isEqualTo("10637");
            // the lower-case spelling is the same station (ids are normalized)
            Station lower = new Station("q246", "x", 49.0, 9.1, 180);
            assertThat(cache.refreshInProgress(lower)).isTrue();
            release.countDown();
            assertThat(old.get(5, TimeUnit.SECONDS).status()).isEqualTo(ForecastSnapshot.Status.MISSING);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    /**
     * MINOR (opt-in): a forced {@code refresh()} (the M3 "refresh now" button) that arrives while a scheduled
     * refresh is stuck in a slow exchange is dropped. The caller gets the old snapshot back, and nothing in the
     * returned {@link ForecastSnapshot} says that no fetch happened or that one is still running; when the
     * running fetch then fails, the next retry is 15 minutes away. Expected: the snapshot exposes "refresh in
     * progress" (or the forced call waits for the running fetch with a bound), so the UI can say so.
     */
    @Test
    void forcedRefreshDuringARunningRefreshIsDroppedSilently() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch inFetch = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ForecastSource source = (station, previous) -> {
            if (calls.incrementAndGet() == 2) {
                inFetch.countDown();
                await(release);
                throw new FetchException("did not complete within PT30S", -1);
            }
            return forecastFor(station);
        };
        ForecastCache cache = new ForecastCache(source, null, RefreshPolicy.defaults(), clock);
        cache.refresh(q246);
        clock.advance(Duration.ofHours(1));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<ForecastSnapshot> scheduled = pool.submit(() -> cache.refreshIfDue(q246));
            assertThat(inFetch.await(5, TimeUnit.SECONDS)).isTrue();
            ForecastSnapshot manual = pool.submit(() -> cache.refresh(q246)).get(2, TimeUnit.SECONDS);
            release.countDown();
            scheduled.get(5, TimeUnit.SECONDS);

            // the manual refresh did not fetch, yet its result is indistinguishable from a successful one
            assertThat(calls).hasValue(2);
            assertThat(manual.status())
                    .as("forced refresh that did not fetch must not look like a fresh result")
                    .isNotEqualTo(ForecastSnapshot.Status.FRESH);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
