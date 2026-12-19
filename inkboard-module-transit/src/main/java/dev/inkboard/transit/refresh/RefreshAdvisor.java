package dev.inkboard.transit.refresh;

import dev.inkboard.transit.commute.Commute;
import dev.inkboard.transit.commute.CommuteWindows;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;

/**
 * Derives the Kindle refresh interval from the commutes shown on a target.
 *
 * <p>Rule: inside any window or lead time refresh every {@code insideWindow}, otherwise every
 * {@code outsideWindow}; but never sleep past the next boundary (a lead time or window starts, a window ends),
 * so the device wakes up exactly when the board must appear or disappear. The result is never shorter than
 * {@code minimum}. Pure function: same input, same output.
 */
public final class RefreshAdvisor {

    private RefreshAdvisor() {
    }

    public static RefreshSuggestion suggest(Collection<Commute> commutes, Instant now, ZoneId zone,
                                            RefreshPolicy policy) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(zone, "zone");
        RefreshPolicy p = policy == null ? RefreshPolicy.DEFAULT : policy;
        boolean active = false;
        boolean fetching = false;
        Instant boundary = null;
        for (Commute c : commutes) {
            active |= CommuteWindows.isActive(c, now, zone);
            fetching |= CommuteWindows.shouldFetch(c, now, zone);
            Optional<Instant> b = CommuteWindows.nextBoundary(c, now, zone);
            if (b.isPresent() && (boundary == null || b.get().isBefore(boundary))) {
                boundary = b.get();
            }
        }
        RefreshSuggestion.Mode mode = active ? RefreshSuggestion.Mode.IN_WINDOW
                : fetching ? RefreshSuggestion.Mode.LEAD_TIME : RefreshSuggestion.Mode.IDLE;
        Instant wake = now.plus(fetching ? p.insideWindow() : p.outsideWindow());
        if (boundary != null && boundary.isBefore(wake)) {
            wake = boundary;
        }
        Instant earliest = now.plus(p.minimum());
        if (wake.isBefore(earliest)) {
            wake = earliest;
        }
        return new RefreshSuggestion(mode, Duration.between(now, wake), wake);
    }
}
