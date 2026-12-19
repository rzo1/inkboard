package dev.inkboard.transit.refresh;

import java.time.Duration;
import java.time.Instant;

/**
 * Suggested Kindle refresh.
 *
 * @param mode       why this interval was chosen
 * @param interval   time until the next refresh ({@code nextWakeUp - now})
 * @param nextWakeUp absolute time of the next refresh
 */
public record RefreshSuggestion(Mode mode, Duration interval, Instant nextWakeUp) {

    public enum Mode {
        /** At least one commute window is active now. */
        IN_WINDOW,
        /** No window is active, but a window's lead time has begun. */
        LEAD_TIME,
        /** Outside all windows and lead times. */
        IDLE
    }
}
