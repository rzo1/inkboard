package dev.inkboard.transit.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.transit.TestSupport.MutableClock;
import dev.inkboard.transit.cache.DepartureCache;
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
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.runtime.PrefetchLoop;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Opt-in test: {@code PARSE} and {@code PROVIDER_ERROR} never back off the
 * provider. A provider-wide outage that answers {@code 200} with an HTML maintenance page (or a captive portal /
 * proxy error page) is a {@code PARSE} error for <em>every</em> stop, so the provider is asked once per TTL and stop
 * for as long as the outage lasts, exactly the healthy volume. The design says: "A provider outage costs a
 * few calls per 5 min, not one per minute and stop". Expected: when every stop of a provider fails the same way
 * (or the answer is not the provider's format at all), the provider backs off as for any other outage.
 */
class M5R3OutageAsParseErrorAdversaryTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void aMaintenancePageForEveryStopMustBackOffTheProvider() {
        Instant start = ZonedDateTime.of(2026, 12, 7, 6, 30, 0, 0, BERLIN).toInstant();
        MutableClock clock = new MutableClock(start);
        AtomicInteger requests = new AtomicInteger();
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
                requests.incrementAndGet();
                // EFA-BW down for maintenance: HTTP 200 with an HTML page, as the real parser sees it
                JsonValues.parseObject("<html><body><h1>Wartungsarbeiten</h1></body></html>");
                return List.of();
            }
        };
        DepartureCache cache = new DepartureCache(clock, DepartureCache.DEFAULT_TTL,
                DepartureCache.DEFAULT_MAX_STALE_AGE, RateLimiters.withDefaults(clock),
                DepartureCache.DEFAULT_FETCH_LIMIT, Runnable::run, DepartureCache.DEFAULT_REFRESH_GRACE,
                DepartureCache.DEFAULT_WAIT_TIMEOUT, DepartureCache.DEFAULT_MAX_ENTRIES);
        List<DisplayWindow> windows = List.of(DisplayWindow.of(EnumSet.allOf(DayOfWeek.class), "06:00", "09:00"));
        List<Commute> commutes = List.of(
                new Commute("1", "Anna Bahn", List.of(), "efa-bw", "de:08125:1438", null, 5, 5, windows,
                        Duration.ZERO),
                new Commute("2", "Anna Bus", List.of(), "efa-bw", "de:08125:1438:5:Hp2", null, 5, 5, windows,
                        Duration.ZERO),
                new Commute("3", "Ben Bahn", List.of(), "efa-bw", "de:08121:26", null, 5, 5, windows,
                        Duration.ZERO),
                new Commute("4", "Ben Bus", List.of(), "efa-bw", "de:08125:4000", null, 5, 5, windows,
                        Duration.ZERO));
        PrefetchLoop loop = new PrefetchLoop(() -> commutes, () -> List.of(BERLIN),
                new CommuteDepartureService(id -> Optional.of(provider), cache, clock));

        for (int tick = 0; tick < 40; tick++) { // 20 minutes of outage inside the window
            clock.set(start.plus(PrefetchLoop.PERIOD.multipliedBy(tick)));
            loop.tick();
        }
        // with the provider backoff (1, 2, 4, 5, 5 ... min) 4 stops cost about 4 x 6 = 24 requests in 20 min;
        // without it they cost 4 x 20 = 80
        assertThat(requests.get()).as("requests to a provider answering only maintenance pages for 20 min")
                .isLessThanOrEqualTo(30);
    }
}
