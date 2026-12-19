package dev.inkboard.transit.provider;

import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Stop;

import java.time.Instant;
import java.util.List;

/**
 * Module-local provider SPI for departure data. Implementations are plain Java objects (thread-safe), created
 * from a provider configuration; the M5 integration turns configured providers into CDI-managed instances.
 * All methods may throw {@link TransitProviderException}.
 */
public interface DepartureProvider {

    /** Id of this configured provider instance (unique per installation), e.g. {@code efa-bw}. */
    String id();

    /** Attribution that must be shown next to data from this provider. */
    Attribution attribution();

    /** Whether {@link #searchStops(String)} performs a real name search (false: it only accepts stop ids). */
    default boolean supportsStopSearch() {
        return true;
    }

    /**
     * Searches stops by name. Returns only stops (no addresses or POIs), best match first. Blank queries return an
     * empty list without a request.
     */
    List<Stop> searchStops(String query);

    /**
     * Departures from a stop, sorted by best known time.
     *
     * @param stopId  provider stop id (global DHID such as {@code de:08125:1438})
     * @param from    first departure time of interest (usually "now")
     * @param limit   maximum number of departures returned after filtering, at least 1
     * @param filters client-side filter applied after parsing; use {@link DepartureFilter#NONE} for everything
     */
    List<Departure> departures(String stopId, Instant from, int limit, DepartureFilter filters);
}
