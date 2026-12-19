package dev.inkboard.transit.commute;

import java.time.Instant;

/** One concrete occurrence of a {@link DisplayWindow}: [start, end). */
public record WindowOccurrence(DisplayWindow window, Instant start, Instant end) {

    public boolean contains(Instant t) {
        return !t.isBefore(start) && t.isBefore(end);
    }
}
