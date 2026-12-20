package dev.inkboard.weather.warnings;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.weather.MutableClock;
import dev.inkboard.weather.forecast.WeatherFailure;
import dev.inkboard.weather.http.FetchException;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WarningsCacheTest {

    private static final LocationKey HERE = WarningFixtures.LAUFFEN;

    @TempDir
    Path dir;

    private final MutableClock clock = new MutableClock(WarningFixtures.DEMO_FETCHED);

    @Test
    void aSuccessfulRefreshIsKeptInMemoryAndOnDisk() {
        WarningsStore store = new WarningsStore(dir);
        WarningsCache cache = new WarningsCache(location -> WarningFixtures.demoSet(), store, clock);
        assertThat(cache.state(HERE)).isEqualTo(WarningsState.EMPTY);
        WarningsState state = cache.refresh(HERE);
        assertThat(state.data()).contains(WarningFixtures.demoSet());
        assertThat(state.lastAttempt()).isEqualTo(WarningFixtures.DEMO_FETCHED);
        assertThat(state.lastError()).isNull();
        assertThat(cache.state(HERE)).isSameAs(state);

        // a new process: the file is the last known state, the render has it at once
        WarningsCache restarted = new WarningsCache(location -> {
            throw new AssertionError("no fetch on the render path");
        }, store, clock);
        assertThat(restarted.state(HERE).data()).contains(WarningFixtures.demoSet());
        assertThat(restarted.state(HERE).lastAttempt()).isNull();
    }

    @Test
    void aFailureKeepsTheLastDataAndRecordsTheError() {
        AtomicReference<IOException> failure = new AtomicReference<>();
        WarningsCache cache = new WarningsCache(location -> {
            if (failure.get() != null) {
                throw failure.get();
            }
            return WarningFixtures.demoSet();
        }, null, clock);
        cache.refresh(HERE);
        failure.set(new FetchException("HTTP 503 for https://maps.dwd.de/geoserver/dwd/ows", 503));
        clock.advance(Duration.ofMinutes(10));
        WarningsState state = cache.refresh(HERE);
        assertThat(state.data()).contains(WarningFixtures.demoSet());
        assertThat(state.lastError()).contains("503");
        assertThat(state.failure()).isEqualTo(WeatherFailure.HTTP_STATUS);
        assertThat(state.lastAttempt()).isEqualTo(clock.instant());

        failure.set(new WarningsParseException("DWD answer is not JSON"));
        assertThat(cache.refresh(HERE).failure()).isEqualTo(WeatherFailure.INVALID_RESPONSE);
    }

    @Test
    void dueAfterOneIntervalFromTheLastAttemptOrTheCachedData() throws Exception {
        WarningsStore store = new WarningsStore(dir);
        store.save(HERE, WarningFixtures.demoSet());
        WarningsCache cache = new WarningsCache(location -> WarningFixtures.demoSet(), store, clock);
        Duration interval = Duration.ofMinutes(10);
        assertThat(cache.isDue(HERE, interval, WarningFixtures.DEMO_FETCHED.plusSeconds(599))).isFalse();
        assertThat(cache.isDue(HERE, interval, WarningFixtures.DEMO_FETCHED.plusSeconds(600))).isTrue();
        clock.set(WarningFixtures.DEMO_FETCHED.plus(Duration.ofMinutes(30)));
        cache.refresh(HERE);
        assertThat(cache.isDue(HERE, interval, clock.instant().plusSeconds(60))).isFalse();
        assertThat(cache.isDue(new LocationKey(52.5, 13.4), interval, clock.instant())).as("never fetched").isTrue();
        // the status page's "next fetch" is the moment isDue turns true
        assertThat(cache.nextAttempt(HERE, interval, clock.instant())).isEqualTo(clock.instant().plus(interval));
        assertThat(cache.nextAttempt(new LocationKey(52.5, 13.4), interval, clock.instant()))
                .isEqualTo(clock.instant());
    }

    @Test
    void theRenderPathNeverWaitsForARunningFetch() throws Exception {
        CountDownLatch fetching = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        WarningsCache cache = new WarningsCache(location -> {
            if (calls.incrementAndGet() > 1) {
                fetching.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return WarningFixtures.demoSet();
        }, null, clock);
        cache.refresh(HERE);
        WarningsState before = cache.state(HERE);
        CompletableFuture<WarningsState> running = CompletableFuture.supplyAsync(() -> cache.refresh(HERE));
        try {
            assertThat(fetching.await(10, TimeUnit.SECONDS)).isTrue();
            long start = System.nanoTime();
            for (int i = 0; i < 100; i++) {
                assertThat(cache.state(HERE)).isSameAs(before);
                assertThat(cache.state(new LocationKey(1, 1))).isEqualTo(WarningsState.EMPTY);
            }
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        } finally {
            release.countDown();
        }
        assertThat(running.get(10, TimeUnit.SECONDS).data()).isPresent();
    }

    @Test
    void aSourceReturningNothingIsAnError() {
        WarningsCache cache = new WarningsCache(location -> null, null, clock);
        WarningsState state = cache.refresh(HERE);
        assertThat(state.data()).isEmpty();
        assertThat(state.lastError()).isEqualTo("source returned no warnings");
        assertThat(new WarningSet(Instant.EPOCH, List.of()).areaName()).isEmpty();
    }
}
