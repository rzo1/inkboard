package dev.inkboard.transit.refresh;

import java.time.Duration;
import java.util.Objects;

/**
 * Refresh intervals for the Kindle.
 *
 * @param insideWindow  interval inside a transit window or its lead time (2–5 min recommended; 1–30 min allowed)
 * @param outsideWindow interval outside all windows (battery); 5 min – 24 h
 * @param minimum       lower bound for any suggested interval (protects against wake-up storms around window
 *                      boundaries); 30 s – {@code insideWindow}
 */
public record RefreshPolicy(Duration insideWindow, Duration outsideWindow, Duration minimum) {

    /** 3 min inside, 60 min outside, at least 1 min. */
    public static final RefreshPolicy DEFAULT =
            new RefreshPolicy(Duration.ofMinutes(3), Duration.ofMinutes(60), Duration.ofMinutes(1));

    public RefreshPolicy {
        Objects.requireNonNull(insideWindow, "insideWindow");
        Objects.requireNonNull(outsideWindow, "outsideWindow");
        Objects.requireNonNull(minimum, "minimum");
        if (insideWindow.compareTo(Duration.ofMinutes(1)) < 0 || insideWindow.compareTo(Duration.ofMinutes(30)) > 0) {
            throw new IllegalArgumentException("insideWindow must be 1..30 min");
        }
        if (outsideWindow.compareTo(Duration.ofMinutes(5)) < 0 || outsideWindow.compareTo(Duration.ofHours(24)) > 0) {
            throw new IllegalArgumentException("outsideWindow must be 5 min..24 h");
        }
        if (outsideWindow.compareTo(insideWindow) < 0) {
            throw new IllegalArgumentException("outsideWindow must not be shorter than insideWindow");
        }
        if (minimum.compareTo(Duration.ofSeconds(30)) < 0 || minimum.compareTo(insideWindow) > 0) {
            throw new IllegalArgumentException("minimum must be 30 s..insideWindow");
        }
    }
}
