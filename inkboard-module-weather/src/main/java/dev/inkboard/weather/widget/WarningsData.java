package dev.inkboard.weather.widget;

import dev.inkboard.weather.warnings.WarningsState;
import java.time.Duration;
import java.util.Objects;

/**
 * What the warnings widget gets for one render.
 *
 * @param state      the cached warnings of the target's location, {@code null} if the target has no location
 * @param staleAfter how old the data may get before it counts as stale (footer marker and the widget's own)
 * @param scheduled  whether the background fetch covers this location (or it is not known yet, before the first
 *                   check); {@code false} for a preview of the widget on a disabled or not yet saved page, which
 *                   then says why there is no data instead of "being fetched"
 */
public record WarningsData(WarningsState state, Duration staleAfter, boolean scheduled) {

    public WarningsData {
        Objects.requireNonNull(staleAfter, "staleAfter");
    }

    public static WarningsData noLocation() {
        return new WarningsData(null, Duration.ofMinutes(30), true);
    }

    public static WarningsData of(WarningsState state, Duration staleAfter) {
        return of(state, staleAfter, true);
    }

    public static WarningsData of(WarningsState state, Duration staleAfter, boolean scheduled) {
        return new WarningsData(Objects.requireNonNull(state, "state"), staleAfter, scheduled);
    }

    public boolean hasLocation() {
        return state != null;
    }
}
