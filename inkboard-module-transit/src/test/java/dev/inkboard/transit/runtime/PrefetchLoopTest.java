package dev.inkboard.transit.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.schedule.RefreshWindow;
import dev.inkboard.transit.TestSupport.MutableClock;
import dev.inkboard.transit.cache.DepartureCache;
import dev.inkboard.transit.commute.Commute;
import dev.inkboard.transit.commute.CommuteDepartureService;
import dev.inkboard.transit.commute.DisplayWindow;
import dev.inkboard.transit.config.CommuteRecord;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.schedule.TransitRefreshWindows;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The background prefetch over a simulated week: outbound calls only inside windows and their lead time. */
class PrefetchLoopTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void overAWeekTheProviderIsOnlyCalledInsideWindowsOrTheirLeadTime() {
        // the week of the autumn DST change: Sunday 25 Oct 2026 has 25 hours
        Instant start = ZonedDateTime.of(2026, 10, 19, 0, 0, 0, 0, BERLIN).toInstant();
        MutableClock clock = new MutableClock(start);
        List<Instant> calls = new ArrayList<>();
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
                calls.add(clock.instant());
                return List.of();
            }
        };
        Queue<Runnable> queued = new ArrayDeque<>();
        DepartureCache cache = new DepartureCache(clock, DepartureCache.DEFAULT_TTL,
                DepartureCache.DEFAULT_MAX_STALE_AGE,
                new dev.inkboard.transit.cache.RateLimiters(clock, 6, 6, Duration.ofMinutes(1)),
                DepartureCache.DEFAULT_FETCH_LIMIT, queued::add, DepartureCache.DEFAULT_REFRESH_GRACE,
                DepartureCache.DEFAULT_WAIT_TIMEOUT, DepartureCache.DEFAULT_MAX_ENTRIES);
        Set<DayOfWeek> workdays = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);
        Commute morning = new Commute("1", "Morgens", List.of(), "efa-bw", "de:08125:1438", null, 5, 5,
                List.of(DisplayWindow.of(workdays, "06:30", "08:00"), DisplayWindow.of(Set.of(DayOfWeek.SUNDAY),
                        "02:15", "02:45")), Duration.ofMinutes(10));
        PrefetchLoop loop = new PrefetchLoop(() -> List.of(morning), () -> List.of(BERLIN),
                new CommuteDepartureService(id -> Optional.of(provider), cache, clock));

        Instant end = start.plus(Duration.ofDays(7));
        while (clock.instant().isBefore(end)) {
            loop.tick();
            for (Runnable task = queued.poll(); task != null; task = queued.poll()) {
                task.run();
            }
            clock.advance(PrefetchLoop.PERIOD);
        }

        assertThat(calls).isNotEmpty();
        for (Instant call : calls) {
            LocalDateTime local = LocalDateTime.ofInstant(call, BERLIN);
            LocalTime time = local.toLocalTime();
            boolean workdayMorning = workdays.contains(local.getDayOfWeek())
                    && !time.isBefore(LocalTime.of(6, 20)) && time.isBefore(LocalTime.of(8, 0));
            boolean sundayNight = local.getDayOfWeek() == DayOfWeek.SUNDAY
                    && !time.isBefore(LocalTime.of(2, 5)) && time.isBefore(LocalTime.of(2, 45));
            assertThat(workdayMorning || sundayNight).as("call at " + local).isTrue();
        }
        // about one call per TTL inside the 100 min of each workday (lead + window)
        long mondayCalls = calls.stream().filter(c -> LocalDateTime.ofInstant(c, BERLIN).getDayOfWeek()
                == DayOfWeek.MONDAY).count();
        assertThat(mondayCalls).isBetween(80L, 210L);
        // the repeated hour 02:00-03:00 on the DST Sunday: the window occurs twice
        long sundayCalls = calls.stream().filter(c -> LocalDateTime.ofInstant(c, BERLIN).getDayOfWeek()
                == DayOfWeek.SUNDAY).count();
        assertThat(sundayCalls).isGreaterThan(50L);
    }

    @Test
    void refreshWindowsAddTheLeadTimeAlsoAcrossMidnight() {
        Set<DayOfWeek> monday = EnumSet.of(DayOfWeek.MONDAY);
        CommuteRecord early = new CommuteRecord(1, "Früh", List.of(PersonRef.of(1)), "efa-bw", "s", "s", List.of(),
                List.of(), List.of(), Set.of(), List.of(), 5, 5, 15, 2, true,
                List.of(DisplayWindow.ofMinutes(monday, 5, 60)));
        assertThat(TransitRefreshWindows.windows(early)).containsExactlyInAnyOrder(
                new RefreshWindow(monday, 5, 60, 2),
                new RefreshWindow(EnumSet.of(DayOfWeek.SUNDAY), 1430, 1440, 2),
                new RefreshWindow(monday, 0, 5, 2));
        CommuteRecord midnight = new CommuteRecord(2, "Null", List.of(), "efa-bw", "s", "s", List.of(), List.of(),
                List.of(), Set.of(), List.of(), 5, 5, 10, 4, true, List.of(DisplayWindow.ofMinutes(monday, 0, 30)));
        assertThat(TransitRefreshWindows.windows(midnight)).containsExactlyInAnyOrder(
                new RefreshWindow(monday, 0, 30, 4), new RefreshWindow(EnumSet.of(DayOfWeek.SUNDAY), 1430, 1440, 4));
    }
}
