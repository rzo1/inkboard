package dev.inkboard.weather.warnings;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * The warnings of one location as fetched at one time (already deduplicated, expired ones included: the render
 * drops them at its own clock).
 *
 * @param fetchedAt when the fetch succeeded
 * @param warnings  the warnings, ordered by {@link WarningMerger#ORDER}
 */
public record WarningSet(Instant fetchedAt, List<Warning> warnings) {

    public WarningSet {
        Objects.requireNonNull(fetchedAt, "fetchedAt");
        warnings = List.copyOf(warnings);
    }

    /** The municipality of the warnings (first non-empty area name), empty if unknown or no warnings. */
    public String areaName() {
        return warnings.stream().map(Warning::areaName).filter(name -> !name.isEmpty()).findFirst().orElse("");
    }

    /** The warnings that are not over at {@code now}, in display order. */
    public List<Warning> current(Instant now) {
        return warnings.stream().filter(w -> !w.isExpired(now)).sorted(WarningMerger.ORDER).toList();
    }
}
