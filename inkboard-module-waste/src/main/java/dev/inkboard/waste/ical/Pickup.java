package dev.inkboard.waste.ical;

import java.time.LocalDate;
import java.util.Objects;

/**
 * One pickup of a feed: the day and the event's summary (unescaped, one line, at most
 * {@value PickupExpander#MAX_SUMMARY_LENGTH} characters). The waste type is derived from the summary when the data is
 * read, so changed keyword rules apply at once without fetching again.
 */
public record Pickup(LocalDate date, String summary) {

    public Pickup {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(summary, "summary");
    }
}
