package dev.inkboard.transit.commute;

import dev.inkboard.transit.cache.DepartureCache;
import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.TransitProviderException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Gatekeeper between widgets and providers: fetches (through the cache) only when
 * {@link CommuteWindows#shouldFetch} allows it; outside windows and lead time no provider is called.
 * {@link #view} is a render path and uses {@link DepartureCache#snapshot}: it returns the last known state at once
 * (or "loading" on a cold cache, {@link DepartureSnapshot#loading()}) and never waits for the network.
 * Plain class; the M5 integration wraps it in an application-scoped CDI bean.
 */
public final class CommuteDepartureService {

    private final Function<String, Optional<DepartureProvider>> providers;
    private final DepartureCache cache;
    private final Clock clock;

    /**
     * @param providers looks up a configured provider by id
     */
    public CommuteDepartureService(Function<String, Optional<DepartureProvider>> providers, DepartureCache cache,
                                   Clock clock) {
        this.providers = Objects.requireNonNull(providers, "providers");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Prefetch for a single commute ({@link #prefetch(Collection, Collection)}): refreshes its stop in the background
     * if it is inside its lead time or window and the data is about one TTL old. Outside lead time and windows
     * nothing is fetched. Never waits.
     *
     * @return true if a refresh was started
     */
    public boolean prefetch(Commute commute, ZoneId zone) {
        return prefetch(List.of(commute), List.of(zone)) > 0;
    }

    /**
     * One prefetch pass over all commutes: the distinct (provider, stop) pairs of the commutes inside a window or
     * lead time in any of the zones are refreshed in the background, at most once per TTL each
     * ({@link DepartureCache#prefetch}). Commutes on the same stop share one request; the stops are visited oldest
     * data first, so when the prefetch budget is short they take turns instead of the last one always losing.
     *
     * @return the number of refreshes started
     */
    public int prefetch(Collection<Commute> commutes, Collection<ZoneId> zones) {
        Map<Commute, Collection<ZoneId>> paired = new LinkedHashMap<>();
        for (Commute commute : commutes) {
            paired.put(commute, zones);
        }
        return prefetch(paired);
    }

    /**
     * Like {@link #prefetch(Collection, Collection)}, but each commute is checked only in the zones of the targets
     * that show it: a commute shown on a Berlin target is fetched inside its windows in Berlin wall time only, not
     * also in the windows of another target's zone.
     */
    public int prefetch(Map<Commute, ? extends Collection<ZoneId>> zonesByCommute) {
        Instant now = clock.instant();
        Map<List<String>, DepartureProvider> due = new LinkedHashMap<>();
        for (Map.Entry<Commute, ? extends Collection<ZoneId>> entry : zonesByCommute.entrySet()) {
            Commute commute = entry.getKey();
            List<String> key = List.of(commute.providerId(), commute.stopId());
            if (due.containsKey(key)
                    || entry.getValue().stream().noneMatch(z -> CommuteWindows.shouldFetch(commute, now, z))) {
                continue;
            }
            providers.apply(commute.providerId()).ifPresent(p -> due.put(key, p));
        }
        List<Map.Entry<List<String>, DepartureProvider>> order = new ArrayList<>(due.entrySet());
        order.sort(Comparator.comparing(e -> cache.lastAttempt(e.getKey().get(0), e.getKey().get(1))
                .orElse(Instant.MIN)));
        int started = 0;
        for (Map.Entry<List<String>, DepartureProvider> entry : order) {
            if (cache.prefetch(entry.getValue(), entry.getKey().get(1))) {
                started++;
            }
        }
        return started;
    }

    /**
     * @param zone       the target's time zone (windows are local times)
     * @param showMissed keep departures that can no longer be reached on foot
     */
    public CommuteView view(Commute commute, ZoneId zone, boolean showMissed) {
        return view(commute, zone, showMissed, clock.instant());
    }

    /**
     * Like {@link #view(Commute, ZoneId, boolean)} for a given instant (the render clock, so an image is
     * deterministic for its clock): windows, rows and "leave in" are computed for {@code now}; the cache state
     * (age, stale) is the cache's own. Whether a due refresh may start is decided by the <em>real</em> clock: a
     * preview at another time ({@code ?at=}) inside a window only reads the cache and never makes a request.
     */
    public CommuteView view(Commute commute, ZoneId zone, boolean showMissed, Instant now) {
        if (!CommuteWindows.shouldFetch(commute, now, zone)) {
            return new CommuteView.Inactive(commute, CommuteWindows.nextWindowStart(commute, now, zone));
        }
        boolean active = CommuteWindows.isActive(commute, now, zone);
        Optional<DepartureProvider> provider = providers.apply(commute.providerId());
        if (provider.isEmpty()) {
            return new CommuteView.Board(commute, active, List.of(), DepartureSnapshot.error(
                    new TransitProviderException(TransitProviderException.Kind.NOT_CONFIGURED,
                            "provider '" + commute.providerId() + "' is not configured")), null);
        }
        // render path: never wait for the network; a due refresh runs in the background
        DepartureSnapshot snapshot = CommuteWindows.shouldFetch(commute, clock.instant(), zone)
                ? cache.snapshot(provider.get(), commute.stopId())
                : cache.peek(provider.get(), commute.stopId());
        List<CommuteBoard.Row> rows = CommuteBoard.rows(commute, snapshot.departures(), now, showMissed);
        return new CommuteView.Board(commute, active, rows, snapshot, provider.get().attribution());
    }
}
