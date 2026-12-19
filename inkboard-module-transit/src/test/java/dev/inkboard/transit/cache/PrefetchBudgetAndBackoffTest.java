package dev.inkboard.transit.cache;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.transit.TestSupport.MutableClock;
import dev.inkboard.transit.commute.Commute;
import dev.inkboard.transit.commute.CommuteDepartureService;
import dev.inkboard.transit.commute.DisplayWindow;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.runtime.PrefetchLoop;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/**
 * The prefetch's request volume and the rate limits agree by design: one request per distinct active stop and TTL,
 * deduplicated across commutes, with an own budget that renders and previews cannot use up, stops visited oldest
 * data first; a failing provider backs off exponentially.
 */
class PrefetchBudgetAndBackoffTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private final MutableClock clock = new MutableClock(ZonedDateTime.of(2026, 12, 7, 6, 30, 0, 0, BERLIN)
            .toInstant());
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private final AtomicBoolean failing = new AtomicBoolean();

    private final DepartureProvider provider = new DepartureProvider() {
        @Override
        public String id() {
            return "efa-bw";
        }

        @Override
        public Attribution attribution() {
            return Attributions.EFA_BW;
        }

        @Override
        public boolean supportsStopSearch() {
            return false;
        }

        @Override
        public List<Stop> searchStops(String query) {
            return List.of();
        }

        @Override
        public List<Departure> departures(String stopId, Instant from, int limit, DepartureFilter filters) {
            requests.add(stopId);
            if (failing.get()) {
                throw new TransitProviderException(TransitProviderException.Kind.HTTP_STATUS, "HTTP 503");
            }
            return List.of();
        }
    };

    private DepartureCache cache() {
        return new DepartureCache(clock, DepartureCache.DEFAULT_TTL, DepartureCache.DEFAULT_MAX_STALE_AGE,
                RateLimiters.withDefaults(clock), DepartureCache.DEFAULT_FETCH_LIMIT, Runnable::run,
                DepartureCache.DEFAULT_REFRESH_GRACE, DepartureCache.DEFAULT_WAIT_TIMEOUT,
                DepartureCache.DEFAULT_MAX_ENTRIES);
    }

    private static Commute commute(String id, String stop) {
        return new Commute(id, "Commute " + id, List.of(), "efa-bw", stop, null, 5, 5,
                List.of(DisplayWindow.of(EnumSet.allOf(DayOfWeek.class), "06:00", "09:00")), Duration.ofMinutes(10));
    }

    @Test
    void householdPlusPreviewsOneRequestPerStopAndMinuteAndNeverStale() {
        DepartureCache cache = cache();
        // two persons, train + bus each; Anna and Ben share the station: 3 distinct stops
        List<Commute> commutes = List.of(commute("1", "train"), commute("2", "train"), commute("3", "bus-a"),
                commute("4", "bus-b"));
        PrefetchLoop loop = new PrefetchLoop(() -> commutes, () -> List.of(BERLIN),
                new CommuteDepartureService(id -> Optional.of(provider), cache, clock));
        for (int tick = 0; tick < 60; tick++) { // 30 minutes
            loop.tick();
            if (tick % 2 == 1) {
                // an admin hammers the preview: the interactive bucket runs dry, the prefetch does not care
                for (int i = 0; i < 10; i++) {
                    cache.fetchNowBlocking(provider, "train");
                }
            }
            for (String stop : List.of("train", "bus-a", "bus-b")) {
                DepartureSnapshot s = cache.snapshot(provider, stop);
                assertThat(s.error()).as(tick + " " + stop).isNull();
                assertThat(s.age()).as(tick + " " + stop).isLessThanOrEqualTo(Duration.ofSeconds(60));
            }
            clock.advance(PrefetchLoop.PERIOD);
        }
        long bus = requests.stream().filter("bus-a"::equals).count();
        assertThat(bus).as("one request per minute for 30 minutes").isEqualTo(30);
    }

    @Test
    void moreStopsThanTheBudgetTakeTurnsOldestFirst() {
        DepartureCache cache = cache();
        List<Commute> commutes = new ArrayList<>();
        for (int i = 0; i < DepartureCache.PREFETCH_BUDGET + 4; i++) {
            commutes.add(commute(Integer.toString(i), "stop-" + i));
        }
        PrefetchLoop loop = new PrefetchLoop(() -> commutes, () -> List.of(BERLIN),
                new CommuteDepartureService(id -> Optional.of(provider), cache, clock));
        for (int tick = 0; tick < 20; tick++) {
            loop.tick();
            clock.advance(PrefetchLoop.PERIOD);
        }
        for (Commute c : commutes) {
            assertThat(requests).as("every stop gets its turn").contains(c.stopId());
        }
        assertThat(requests.size()).as("at most the budget per minute (10 min)")
                .isLessThanOrEqualTo(DepartureCache.PREFETCH_BUDGET * 11);
    }

    @Test
    void aFailingProviderBacksOffUpToFiveMinutesAndSuccessResets() {
        DepartureCache cache = cache();
        failing.set(true);
        List<Instant> asked = new ArrayList<>();
        for (int second = 0; second <= 30 * 60; second += 30) {
            int before = requests.size();
            cache.prefetch(provider, "train");
            cache.snapshot(provider, "train"); // renders do not bypass the backoff
            if (requests.size() > before) {
                asked.add(clock.instant());
            }
            clock.advance(Duration.ofSeconds(30));
        }
        List<Long> gaps = new ArrayList<>();
        for (int i = 1; i < asked.size(); i++) {
            gaps.add(Duration.between(asked.get(i - 1), asked.get(i)).toSeconds());
        }
        assertThat(gaps).startsWith(60L, 120L, 240L, 300L, 300L);
        assertThat(cache.backoff("efa-bw")).isPresent();

        failing.set(false);
        clock.advance(Duration.ofMinutes(5));
        assertThat(cache.prefetch(provider, "train")).isTrue();
        assertThat(cache.backoff("efa-bw")).isEmpty();
    }
}
