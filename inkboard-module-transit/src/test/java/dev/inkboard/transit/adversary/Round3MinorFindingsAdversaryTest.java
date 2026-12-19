package dev.inkboard.transit.adversary;

import dev.inkboard.transit.TestSupport.MutableClock;
import dev.inkboard.transit.cache.DepartureCache;
import dev.inkboard.transit.commute.Commute;
import dev.inkboard.transit.commute.CommuteDepartureService;
import dev.inkboard.transit.commute.DisplayWindow;
import dev.inkboard.transit.runtime.PrefetchLoop;
import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.cache.RateLimiters;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.provider.efa.EfaResponseParser;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.Optional;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static dev.inkboard.transit.TestSupport.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * ADVERSARY round 3 [MINOR] findings; fixed ones run by default. The render-cadence test stays opt-in
 * ({@code -Dinkboard.adversary.minor=true}): it is an M5 requirement (scheduler + {@code DepartureCache.prefetch}),
 * not reachable through {@code snapshot()} alone.
 */
class Round3MinorFindingsAdversaryTest {

    static final Instant T0 = Instant.parse("2026-12-07T05:30:00Z");
    static final String STOP = "de:08125:1438";

    private static DepartureProvider provider(IntFunction<List<Departure>> answer, AtomicInteger calls) {
        return new DepartureProvider() {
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
                return answer.apply(calls.incrementAndGet());
            }
        };
    }

    private static List<Departure> one(Instant at) {
        return List.of(Departure.builder().plannedTime(at.plusSeconds(600)).lineNumber("MEX12").build());
    }

    private static DepartureCache cache(MutableClock clock, Executor executor) {
        return new DepartureCache(clock, Duration.ofSeconds(60), Duration.ofHours(2),
                new RateLimiters(clock, 100, 100, Duration.ofMinutes(1)), 40, executor, Duration.ZERO,
                Duration.ofSeconds(2), 64);
    }

    /**
     * [MINOR] {@code startRefresh} only handles {@link java.util.concurrent.RejectedExecutionException}. Any other
     * exception from {@code execute} (e.g. {@code IllegalStateException}/{@code ContextNotActiveException} from a
     * proxied or shut-down managed executor) escapes {@code snapshot()} – the render path, documented as "never
     * throws" – and leaves the placeholder future in {@code inFlight} forever (DepartureCache.java:225-233).
     */
    @Test
    void snapshotMustNotThrowWhenTheExecutorFails() {
        MutableClock clock = new MutableClock(T0);
        AtomicInteger calls = new AtomicInteger();
        DepartureCache cache = cache(clock, r -> {
            throw new IllegalStateException("executor not available");
        });
        assertThatCode(() -> cache.snapshot(provider(n -> one(T0), calls), STOP))
                .as("render path threw").doesNotThrowAnyException();
    }

    /** Same root cause: after one failed {@code execute} the key never refreshes again (refreshing stuck at true). */
    @Test
    void oneFailedSubmitMustNotWedgeTheKeyForever() {
        MutableClock clock = new MutableClock(T0);
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger submits = new AtomicInteger();
        DepartureCache cache = cache(clock, r -> {
            if (submits.getAndIncrement() == 0) {
                throw new IllegalStateException("executor not available");
            }
            r.run();
        });
        DepartureProvider p = provider(n -> one(clock.instant()), calls);
        try {
            cache.snapshot(p, STOP);
        } catch (RuntimeException ignored) {
            // covered by the test above
        }
        clock.advance(Duration.ofMinutes(10));
        DepartureSnapshot s = cache.snapshot(p, STOP);
        assertThat(calls).as("provider calls 10 min later (executor works again)").hasValue(1);
        assertThat(s.hasData()).isTrue();
    }

    /**
     * [MINOR] A {@link Throwable} that is not a {@code RuntimeException} (here {@link NoClassDefFoundError}, typical
     * in a container) skips {@code store()} in {@code runRefresh} (DepartureCache.java:243-249): no attempt is
     * recorded, the entry stays "due", and every render starts a new request – the 60 s TTL no longer limits the
     * provider, only the token bucket does. Expected: one call per TTL like any other failure.
     */
    @Test
    void anErrorInTheProviderMustStillCountAsAnAttempt() {
        MutableClock clock = new MutableClock(T0);
        AtomicInteger calls = new AtomicInteger();
        DepartureCache cache = cache(clock, r -> {
            try {
                r.run();
            } catch (Error swallowedByPoolThread) {
                // a pool thread would log it
            }
        });
        DepartureProvider p = provider(n -> {
            throw new NoClassDefFoundError("dev/inkboard/Missing");
        }, calls);
        for (int i = 0; i < 5; i++) {
            cache.snapshot(p, STOP);
            clock.advance(Duration.ofSeconds(5));
        }
        assertThat(calls).as("provider calls within 25 s (TTL 60 s)").hasValue(1);
    }

    /**
     * [MINOR] An in-flight refresh has no age bound. If it never completes (lost task, provider ignoring the HTTP
     * deadline), the key never refreshes again and the old data is reported with {@code error == null,
     * stale == false} – i.e. as fresh – even after {@code maxStaleAge} (2 h), which only applies when an error was
     * recorded (DepartureCache.toSnapshot). Expected: a refresh running longer than {@code waitTimeout}/the HTTP
     * deadline counts as failed (data marked stale, dropped after maxStaleAge) and a new one may start.
     */
    @Test
    void aHungRefreshMustNotPresentHoursOldDataAsFresh() throws Exception {
        MutableClock clock = new MutableClock(T0);
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        DepartureCache cache = cache(clock, r -> Thread.ofVirtual().start(r));
        DepartureProvider p = provider(n -> {
            if (n >= 2) {
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return one(T0);
        }, calls);
        try {
            cache.snapshot(p, STOP);
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (cache.isRefreshing("efa-bw", STOP) && System.nanoTime() < until) {
                Thread.sleep(5);
            }
            clock.advance(Duration.ofSeconds(61));
            cache.snapshot(p, STOP); // starts refresh #2, which hangs
            Thread.sleep(50);
            clock.advance(Duration.ofHours(3));
            DepartureSnapshot s = cache.snapshot(p, STOP);
            assertThat(s.hasData() && !s.stale() && s.error() == null)
                    .as("3 h old departures reported as fresh: age=" + s.age() + " refreshing=" + s.refreshing())
                    .isFalse();
        } finally {
            release.countDown();
        }
    }

    /**
     * [MINOR, M5 requirement] {@code snapshot()} only refreshes when a render asks. Inside a window the Kindle
     * renders every 3 min (RefreshAdvisor) while the TTL is 60 s, so every render finds the entry expired, shows
     * the result of the refresh the <em>previous</em> render started, and starts a new one: real-time data
     * (delays, cancellations) on the Kindle is always one refresh interval old, even with a perfectly fast network.
     * Expected (M5): a background prefetch for commutes inside lead/window (ManagedScheduledExecutorService, every
     * TTL), so a render finds data at most about one TTL old. Here the "network" answers instantly.
     *
     * <p>M5 (builder): enabled. Between the two renders the production background prefetch ({@link PrefetchLoop},
     * scheduled every {@link PrefetchLoop#PERIOD} by the app) runs, for a commute whose window covers T0 (Monday
     * 06:30 Berlin); its refreshes run on the same executor as in production (here: the queue, run at once). The
     * assertion is unchanged. Without the prefetch the test cannot pass unless renders wait for the network.
     */
    @Test
    void aRenderEveryThreeMinutesMustNotAlwaysShowThePreviousCyclesData() {
        MutableClock clock = new MutableClock(T0);
        AtomicInteger calls = new AtomicInteger();
        Queue<Runnable> queued = new ArrayDeque<>();
        DepartureCache cache = cache(clock, queued::add);
        DepartureProvider p = provider(n -> one(clock.instant()), calls);
        Commute commute = new Commute("1", "Arbeit", List.of(), "efa-bw", STOP, null, 5, 5,
                List.of(DisplayWindow.of(EnumSet.allOf(DayOfWeek.class), "06:00", "08:00")), Duration.ofMinutes(10));
        PrefetchLoop prefetch = new PrefetchLoop(() -> List.of(commute), () -> List.of(ZoneId.of("Europe/Berlin")),
                new CommuteDepartureService(id -> Optional.of(p), cache, clock));
        cache.snapshot(p, STOP); // cold: loading, fetch starts
        queued.poll().run(); // network answers at once
        for (int second = 30; second <= 180; second += 30) {
            clock.advance(PrefetchLoop.PERIOD);
            prefetch.tick();
            for (Runnable task = queued.poll(); task != null; task = queued.poll()) {
                task.run();
            }
        }
        DepartureSnapshot second = cache.snapshot(p, STOP);
        Runnable next = queued.poll();
        if (next != null) {
            next.run();
        }
        assertThat(second.age()).as("age of the data on the second Kindle image").isLessThanOrEqualTo(
                Duration.ofSeconds(60));
    }

    /**
     * [MINOR] A configured stop id instead of a stop point id ({@code de:08125:1438}, three segments – what the stop
     * search returns) is parsed as area {@code DE:08125}, platform {@code 1438}: the filter silently matches
     * nothing and the board is empty. Expected: rejected as invalid, or treated as "any platform of this stop".
     */
    @Test
    void aStopIdConfiguredAsPlatformMustNotSilentlyEmptyTheBoard() {
        Departure d = EfaResponseParser.parseDepartures(
                JsonValues.parseObject(fixture("efa/efa-bw-dm-lauffen-bahnhof-2026-12-06.json")),
                ZoneId.of("Europe/Berlin")).getFirst();
        assertThat(d.stopPointId()).startsWith(STOP + ":");
        DepartureFilter f;
        try {
            f = new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of(STOP));
        } catch (IllegalArgumentException rejected) {
            return; // acceptable
        }
        assertThat(f.matches(d)).as("stop id as platform filter matched no departure of that stop").isTrue();
    }

    /**
     * [MINOR] Configured platforms are not normalized like provider platforms: the parser shortens VVS
     * "Gleis 2" to "2" ({@code ProviderText.shortPlatform}), but a filter typed as "Gleis 2" (exactly what the VVS
     * board shows) is compared as "GLEIS2" and matches nothing. Expected: the same shortening on both sides.
     */
    @Test
    void platformTypedAsShownByVvsMustMatch() {
        Departure d = EfaResponseParser.parseDepartures(
                JsonValues.parseObject(fixture("efa/vvs-dm-lauffen-bahnhof-2026-12-06.json")),
                ZoneId.of("Europe/Berlin")).getFirst();
        assertThat(d.plannedPlatform()).isEqualTo("2");
        DepartureFilter gleis2 = new DepartureFilter(Set.of(), Set.of(), Set.of(), Set.of(), Set.of("Gleis 2"));
        assertThat(gleis2.matches(d)).as("filter 'Gleis 2' vs VVS platform 'Gleis 2'").isTrue();
    }
}
