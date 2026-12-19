package dev.inkboard.transit.config;

import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.transit.commute.Commute;
import dev.inkboard.transit.commute.DisplayWindow;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.ProductClass;
import java.time.Duration;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * A stored commute.
 *
 * @param persons        who travels; empty = shared / household
 * @param stopName       display name of the stop as chosen in the stop picker
 * @param destinations   direction filter: substrings of the final destination (any matches)
 * @param via            direction filter: substrings of a stop still ahead (providers that report them)
 * @param lines          line filter, e.g. {@code MEX12}
 * @param products       product filter; empty = all
 * @param platforms      platform filter ("2", "Hp2" or a stop point id)
 * @param leadMinutes    data is fetched (and the Kindle refreshes densely) this long before a window
 * @param refreshMinutes Kindle refresh interval inside the windows and their lead time
 * @param windows        display windows (wall times of the target, playlist semantics)
 * @param version        optimistic version of the stored commute (0 for input and demo data)
 */
public record CommuteRecord(long id, String name, List<PersonRef> persons, String providerId, String stopId,
        String stopName, List<String> destinations, List<String> via, List<String> lines, Set<ProductClass> products,
        List<String> platforms, int walkingMinutes, int maxRows, int leadMinutes, int refreshMinutes, boolean enabled,
        List<DisplayWindow> windows, int version) {

    /** A commute without a stored version (input, demo data). */
    public CommuteRecord(long id, String name, List<PersonRef> persons, String providerId, String stopId,
            String stopName, List<String> destinations, List<String> via, List<String> lines,
            Set<ProductClass> products, List<String> platforms, int walkingMinutes, int maxRows, int leadMinutes,
            int refreshMinutes, boolean enabled, List<DisplayWindow> windows) {
        this(id, name, persons, providerId, stopId, stopName, destinations, via, lines, products, platforms,
                walkingMinutes, maxRows, leadMinutes, refreshMinutes, enabled, windows, 0);
    }

    public CommuteRecord {
        persons = List.copyOf(persons);
        destinations = List.copyOf(destinations);
        via = List.copyOf(via);
        lines = List.copyOf(lines);
        products = products.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(products));
        platforms = List.copyOf(platforms);
        windows = List.copyOf(windows);
    }

    /** Source id for the status page and the footer's stale marker of the data of this commute. */
    public String sourceId() {
        return "transit.commute-" + id;
    }

    public boolean shared() {
        return persons.isEmpty();
    }

    /** The commute model of the departure logic (windows, filter, "leave in"). */
    public Commute toCommute() {
        return new Commute(Long.toString(id), name, persons.stream().map(p -> Long.toString(p.id())).toList(),
                providerId, stopId, filter(), walkingMinutes, maxRows, windows, Duration.ofMinutes(leadMinutes));
    }

    public DepartureFilter filter() {
        return new DepartureFilter(new LinkedHashSet<>(lines), products, new LinkedHashSet<>(destinations), Set.of(),
                new LinkedHashSet<>(platforms), new LinkedHashSet<>(via));
    }

    /** Wire name of a product class: {@code long-distance}, {@code regional}, {@code s-bahn}, {@code bus}, ... */
    public static String wireName(ProductClass product) {
        return switch (product) {
            case LONG_DISTANCE_TRAIN -> "long-distance";
            case REGIONAL_TRAIN -> "regional";
            default -> product.name().toLowerCase(Locale.ROOT).replace('_', '-');
        };
    }

    public static Optional<ProductClass> parseProduct(String text) {
        for (ProductClass product : ProductClass.values()) {
            if (wireName(product).equals(text)) {
                return Optional.of(product);
            }
        }
        return Optional.empty();
    }
}
