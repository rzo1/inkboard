package dev.inkboard.weather.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.forecast.ForecastCache;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.ForecastSource;
import dev.inkboard.weather.forecast.RefreshPolicy;
import dev.inkboard.weather.station.Station;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

/**
 * {@link ForecastCache} documents "{@code snapshot(Station)} never blocks on the network", and the project
 * rules require that outbound failures never break rendering. But {@code refresh} and
 * {@code refreshIfDue} hold the per-station monitor for the whole {@code source.fetch(...)} call (and the
 * fsync of the store), and {@code snapshot} synchronizes on the same monitor. A render request that asks for a
 * snapshot while the scheduler is refreshing therefore waits for the network: up to connect + request
 * timeout, and without bound if the body read stalls (see {@link HttpBodyStallTest}).
 */
class SnapshotBlocksDuringRefreshTest {

    @Test
    void snapshotReturnsWhileARefreshOfTheSameStationIsInProgress() throws Exception {
        Station station = new Station("Q246", "NECKARWESTHEIM KKW", 49.0333, 9.1667, 180);
        CountDownLatch fetching = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ForecastSource slowNetwork = (s, previous) -> {
            fetching.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new IOException("read timed out");
        };
        ForecastCache cache = new ForecastCache(slowNetwork, null, RefreshPolicy.defaults(),
                Clock.fixed(Instant.parse("2026-12-06T10:20:00Z"), ZoneOffset.UTC));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            pool.submit(() -> cache.refresh(station));
            assertThat(fetching.await(5, TimeUnit.SECONDS)).isTrue();

            Future<ForecastSnapshot> render = pool.submit(() -> cache.snapshot(station));
            ForecastSnapshot snapshot;
            try {
                snapshot = render.get(1, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                snapshot = null;
            }
            assertThat(snapshot)
                    .as("snapshot() must not wait for the network while a refresh is running")
                    .isNotNull();
        } finally {
            release.countDown();
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
