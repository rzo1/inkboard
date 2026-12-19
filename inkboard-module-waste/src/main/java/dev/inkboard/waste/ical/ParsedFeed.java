package dev.inkboard.waste.ical;

import java.time.LocalDate;
import java.util.List;

/**
 * The pickups of one feed inside a window of days.
 *
 * @param pickups    sorted by date and summary, no duplicates
 * @param eventCount VEVENTs read from the document
 * @param problems   what was skipped (broken events, unsupported rules, unknown zones, limits); no URLs
 * @param from       first day of the window
 * @param to         last day of the window
 */
public record ParsedFeed(List<Pickup> pickups, int eventCount, List<String> problems, LocalDate from, LocalDate to) {

    public ParsedFeed {
        pickups = List.copyOf(pickups);
        problems = List.copyOf(problems);
    }
}
