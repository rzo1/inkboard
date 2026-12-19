package dev.inkboard.transit.runtime;

import dev.inkboard.transit.commute.Commute;
import dev.inkboard.transit.commute.CommuteDepartureService;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * One tick of the background prefetch (the app runs it every {@link #PERIOD} on the container's
 * {@code ManagedScheduledExecutorService}): the distinct stops of the commutes that are inside a window or its lead
 * time in the zone of a target showing them are refreshed in the background, each about once per cache TTL, oldest
 * data first ({@link CommuteDepartureService#prefetch(Map)}). Outside windows and lead times nothing is fetched.
 * Never waits for the network: the refresh runs on the cache's executor. Plain class, so the timing logic is
 * testable without a container.
 */
public final class PrefetchLoop {

    /**
     * How often the loop looks; each stop is still fetched only about once per TTL (60 s). Half the TTL, so a
     * render finds data at most about one TTL old.
     */
    public static final Duration PERIOD = Duration.ofSeconds(30);

    private final Supplier<? extends Map<Commute, ? extends Collection<ZoneId>>> zonesByCommute;
    private final CommuteDepartureService service;

    /**
     * Every commute in every zone (tests, single-zone setups).
     *
     * @param commutes the commutes to keep fresh
     * @param zones    the time zones their windows are checked in
     */
    public PrefetchLoop(Supplier<List<Commute>> commutes, Supplier<? extends Collection<ZoneId>> zones,
            CommuteDepartureService service) {
        this(() -> {
            Collection<ZoneId> all = zones.get();
            Map<Commute, Collection<ZoneId>> paired = new LinkedHashMap<>();
            for (Commute commute : commutes.get()) {
                paired.put(commute, all);
            }
            return paired;
        }, service);
        Objects.requireNonNull(commutes, "commutes");
        Objects.requireNonNull(zones, "zones");
    }

    /**
     * @param zonesByCommute each commute to keep fresh with the zones of the targets that show it (the app: from the
     *                       targets' layouts)
     */
    public PrefetchLoop(Supplier<? extends Map<Commute, ? extends Collection<ZoneId>>> zonesByCommute,
            CommuteDepartureService service) {
        this.zonesByCommute = Objects.requireNonNull(zonesByCommute, "zonesByCommute");
        this.service = Objects.requireNonNull(service, "service");
    }

    /** @return the number of refreshes started */
    public int tick() {
        Map<Commute, ? extends Collection<ZoneId>> paired = zonesByCommute.get();
        if (paired.isEmpty()) {
            return 0;
        }
        return service.prefetch(paired);
    }
}
