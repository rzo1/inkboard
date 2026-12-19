package dev.inkboard.weather.service;

import dev.inkboard.weather.station.GeoMath;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.station.StationDistance;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Clock;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Which station a target uses: its manual override if there is one, otherwise the station nearest to the
 * target's location. The overrides are kept in memory (loaded once from the database, written through on
 * change), so {@link #resolve} reads no database and no network: it is safe on the render path.
 */
@ApplicationScoped
public class StationAssignments {

    /** Where the station of a target comes from. */
    public enum Source {
        /** chosen by hand in the UI */
        OVERRIDE,
        /** the station nearest to the target's location */
        NEAREST,
        /** none: see {@link Problem} */
        NONE
    }

    /** Why a target has no station. */
    public enum Problem {
        /** the target has neither a location nor an override */
        NO_LOCATION,
        /** the station catalog has not been loaded yet (first start without network) */
        CATALOG_MISSING
    }

    /**
     * @param station    the station, or {@code null} with a {@code problem}
     * @param source     where it comes from
     * @param distanceKm distance between the target's location and the station, {@code null} without location
     * @param problem    why there is no station, or {@code null}
     */
    public record Assignment(Station station, Source source, Double distanceKm, Problem problem) {

        public Optional<Station> optionalStation() {
            return Optional.ofNullable(station);
        }
    }

    @Inject
    private StationOverrideRepository repository;

    @Inject
    private StationService stations;

    @Inject
    private Clock clock;

    /** Target id to station; {@code null} until loaded. Replaced as a whole (copy on write). */
    private volatile Map<String, Station> overrides;

    /** Loads the overrides from the database (startup, or the first use if that came earlier). */
    public synchronized void loadOverrides() {
        overrides = Map.copyOf(repository.all());
    }

    /** All overrides, target id to station. */
    public Map<String, Station> overrides() {
        Map<String, Station> current = overrides;
        if (current == null) {
            loadOverrides();
            current = overrides;
        }
        return current;
    }

    public Optional<Station> override(String targetId) {
        return targetId == null ? Optional.empty() : Optional.ofNullable(overrides().get(targetId));
    }

    /**
     * The station of a target: override, else nearest to the location. Memory only (after the overrides were
     * loaded once), never the network.
     *
     * @param targetId  id of the stored target, or {@code null} (then only the location counts)
     * @param latitude  location of the target, or {@code null}
     * @param longitude see {@code latitude}
     */
    public Assignment resolve(String targetId, Double latitude, Double longitude) {
        boolean located = latitude != null && longitude != null;
        Optional<Station> manual = override(targetId);
        if (manual.isPresent()) {
            Station station = manual.get();
            Double distance = located
                    ? GeoMath.haversineKm(latitude, longitude, station.latitude(), station.longitude()) : null;
            return new Assignment(station, Source.OVERRIDE, distance, null);
        }
        if (!located) {
            return new Assignment(null, Source.NONE, null, Problem.NO_LOCATION);
        }
        Optional<StationDistance> nearest = stations.nearest(latitude, longitude);
        return nearest.map(hit -> new Assignment(hit.station(), Source.NEAREST, hit.distanceKm(), null))
                .orElseGet(() -> new Assignment(null, Source.NONE, null, Problem.CATALOG_MISSING));
    }

    /** Stores an override (database and memory). */
    public synchronized void setOverride(String targetId, Station station) {
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(station, "station");
        repository.put(targetId, station, clock.millis());
        Map<String, Station> copy = new LinkedHashMap<>(overrides());
        copy.put(targetId, station);
        overrides = Map.copyOf(copy);
    }

    /** Removes an override; the target uses its nearest station again. */
    public synchronized boolean removeOverride(String targetId) {
        boolean removed = repository.remove(targetId);
        Map<String, Station> copy = new LinkedHashMap<>(overrides());
        copy.remove(targetId);
        overrides = Map.copyOf(copy);
        return removed;
    }

    /**
     * Removes the overrides of targets that no longer exist.
     *
     * @param existingTargetIds the targets known to the caller
     * @param stillExists       asked again (fresh read) before an override outside that list is removed, so a
     *                          target created after the caller listed the targets keeps its override
     * @return the number removed
     */
    public synchronized int prune(Collection<String> existingTargetIds, Predicate<String> stillExists) {
        Set<String> existing = new HashSet<>(existingTargetIds);
        int removed = 0;
        for (String targetId : Set.copyOf(overrides().keySet())) {
            if (!existing.contains(targetId) && !stillExists.test(targetId)) {
                removeOverride(targetId);
                removed++;
            }
        }
        return removed;
    }
}
