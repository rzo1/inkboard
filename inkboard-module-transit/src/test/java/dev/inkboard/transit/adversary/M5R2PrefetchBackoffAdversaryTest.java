package dev.inkboard.transit.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.transit.TestSupport.MutableClock;
import dev.inkboard.transit.cache.DepartureCache;
import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.cache.RateLimiters;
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
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * M5 adversary, round 2 (MINOR, opt-in): the backoff is per provider, but it is triggered by per-stop errors. One
 * commute with a wrong stop ({@code UNKNOWN_STOP}, a configuration error, not a provider outage) puts the whole
 * provider into a 1-TTL backoff on every round in which its failure lands after the healthy stop's success (with the
 * managed executor that is a coin flip per round). The healthy commutes on the same provider are then refreshed every
 * 90 s instead of every 60 s: renders show data up to ~90 s old without any marker, contrary to "data at most about
 * one TTL old" (documented design). Expected: errors that concern one stop ({@code UNKNOWN_STOP}) do not pause
 * the provider (or the backoff is per stop for such kinds).
 */
class M5R2PrefetchBackoffAdversaryTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void aWrongStopOfOneCommuteMustNotSlowDownTheHealthyCommutesOfTheSameProvider() {
        Instant start = ZonedDateTime.of(2026, 12, 7, 6, 30, 0, 0, BERLIN).toInstant();
        MutableClock clock = new MutableClock(start);
        DepartureProvider provider = new DepartureProvider() {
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
                clock.advance(Duration.ofMillis(200)); // network latency
                if (stopId.equals("typo")) {
                    throw new TransitProviderException(TransitProviderException.Kind.UNKNOWN_STOP,
                            "EFA does not know this stop");
                }
                return List.of();
            }
        };
        DepartureCache cache = new DepartureCache(clock, DepartureCache.DEFAULT_TTL,
                DepartureCache.DEFAULT_MAX_STALE_AGE, RateLimiters.withDefaults(clock),
                DepartureCache.DEFAULT_FETCH_LIMIT, Runnable::run, DepartureCache.DEFAULT_REFRESH_GRACE,
                DepartureCache.DEFAULT_WAIT_TIMEOUT, DepartureCache.DEFAULT_MAX_ENTRIES);
        List<DisplayWindow> windows = List.of(DisplayWindow.of(EnumSet.allOf(DayOfWeek.class), "06:00", "09:00"));
        List<Commute> commutes = List.of(
                new Commute("1", "Anna Bahn", List.of(), "efa-bw", "train", null, 5, 5, windows, Duration.ZERO),
                new Commute("2", "Ben (Tippfehler)", List.of(), "efa-bw", "typo", null, 5, 5, windows,
                        Duration.ZERO));
        PrefetchLoop loop = new PrefetchLoop(() -> commutes, () -> List.of(BERLIN),
                new CommuteDepartureService(id -> Optional.of(provider), cache, clock));

        Duration worst = Duration.ZERO;
        for (int tick = 0; tick < 40; tick++) { // 20 minutes, a tick every 30 s as in production
            clock.set(start.plus(PrefetchLoop.PERIOD.multipliedBy(tick)));
            loop.tick();
            // what a render just before the next tick shows (a render never waits: in production a refresh it
            // starts runs on the executor and the image shows the state before it, as peek returns here)
            clock.set(start.plus(PrefetchLoop.PERIOD.multipliedBy(tick + 1)).minusSeconds(1));
            DepartureSnapshot train = cache.peek(provider, "train");
            assertThat(train.error()).isNull();
            if (train.age().compareTo(worst) > 0) {
                worst = train.age();
            }
        }
        assertThat(worst).as("age of the healthy board at a render").isLessThanOrEqualTo(Duration.ofSeconds(65));
    }
}
