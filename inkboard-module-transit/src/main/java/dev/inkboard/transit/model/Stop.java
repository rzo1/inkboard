package dev.inkboard.transit.model;

import java.util.Objects;
import java.util.Set;

/**
 * A stop (station) as returned by a provider's stop search.
 *
 * @param id          provider stop id; for EFA and DB this is the global DHID, e.g. {@code de:08125:1438}
 * @param name        full display name, e.g. "Lauffen (Neckar), Bahnhof"
 * @param place       locality, e.g. "Lauffen (Neckar)"; may be {@code null}
 * @param coordinates WGS84 position; may be {@code null}
 * @param products    product classes serving the stop; empty if unknown
 */
public record Stop(String id, String name, String place, GeoPoint coordinates, Set<ProductClass> products) {

    public Stop {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        products = products == null ? Set.of() : Set.copyOf(products);
    }
}
