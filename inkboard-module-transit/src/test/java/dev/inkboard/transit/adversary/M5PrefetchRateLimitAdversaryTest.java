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
import dev.inkboard.transit.runtime.PrefetchLoop;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import org.junit.jupiter.api.Test;

/**
 * M5 adversary, round 1: the production prefetch ({@link PrefetchLoop} every 30 s, {@link DepartureCache#prefetch}
 * refreshes once the last attempt is TTL/2 = 30 s old) makes <b>two</b> requests per stop and minute inside a window.
 * The production rate limit ({@link RateLimiters#withDefaults}: burst 6, then 6 per minute per provider) was sized
 * for "one request per stop and minute" (its own Javadoc). With four stops of one provider inside their windows at
 * the same time (two persons, train + bus each) the prefetch alone needs 8 requests per minute: the bucket runs dry.
 * Because the loop always visits the commutes in the same order, the first three stops use up exactly the refill
 * (3 per 30 s) and the fourth stop gets {@code RATE_LIMITED} on <em>every</em> tick from 90 s on: its board stays
 * frozen at the data of the window start (marked stale, "Stand hh:mm" on the Kindle) for the whole window, and is
 * dropped to an error box after 2 h, although the provider is healthy and fast. With three stops any preview or
 * render-triggered refresh starves one stop the same way.
 *
 * <p>Expected: the prefetch's request volume and the rate limit agree (e.g. refresh at the TTL, or a bucket sized for
 * the prefetch), so a healthy provider never yields a stale marker for a household-sized configuration.
 */
class M5PrefetchRateLimitAdversaryTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void fourStopsInsideTheirWindowsMustNotRunIntoTheOwnRateLimit() {
        // Monday 2026-12-07 06:30 Berlin, all four commutes inside 06:00-08:00
        MutableClock clock = new MutableClock(ZonedDateTime.of(2026, 12, 7, 6, 30, 0, 0, BERLIN).toInstant());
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
                return List.of(); // healthy, instant provider
            }
        };
        Queue<Runnable> queued = new ArrayDeque<>();
        DepartureCache cache = new DepartureCache(clock, DepartureCache.DEFAULT_TTL,
                DepartureCache.DEFAULT_MAX_STALE_AGE, RateLimiters.withDefaults(clock),
                DepartureCache.DEFAULT_FETCH_LIMIT, queued::add, DepartureCache.DEFAULT_REFRESH_GRACE,
                DepartureCache.DEFAULT_WAIT_TIMEOUT, DepartureCache.DEFAULT_MAX_ENTRIES);
        List<Commute> commutes = new ArrayList<>();
        List<String> stops = List.of("de:08125:1438", "de:08125:1500", "de:08121:26", "de:08125:2000");
        for (int i = 0; i < stops.size(); i++) {
            commutes.add(new Commute(Integer.toString(i + 1), "Commute " + i, List.of(), "efa-bw", stops.get(i), null,
                    5, 5, List.of(DisplayWindow.of(EnumSet.allOf(DayOfWeek.class), "06:00", "08:00")),
                    Duration.ofMinutes(10)));
        }
        PrefetchLoop loop = new PrefetchLoop(() -> commutes, () -> List.of(BERLIN),
                new CommuteDepartureService(id -> Optional.of(provider), cache, clock));

        List<String> staleSeen = new ArrayList<>();
        for (int tick = 0; tick < 40; tick++) { // 20 minutes
            loop.tick();
            for (Runnable task = queued.poll(); task != null; task = queued.poll()) {
                task.run();
            }
            for (String stop : stops) {
                DepartureSnapshot snapshot = cache.snapshot(provider, stop);
                if (snapshot.stale() || snapshot.error() != null) {
                    staleSeen.add(clock.instant() + " " + stop + " " + snapshot.error());
                }
            }
            for (Runnable task = queued.poll(); task != null; task = queued.poll()) {
                task.run();
            }
            clock.advance(PrefetchLoop.PERIOD);
        }
        assertThat(staleSeen).as("stale/errored snapshots of a healthy provider caused by the own rate limit")
                .isEmpty();
    }
}
