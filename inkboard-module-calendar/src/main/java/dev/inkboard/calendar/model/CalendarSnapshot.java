package dev.inkboard.calendar.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Expanded events of one subscription for one window, plus the fetch metadata they came from.
 * Plain records and {@code java.time} types only, so it can be stored as is (JSON or columns).
 *
 * @param events   sorted by start, then title (see {@code AgendaQueries.ORDER} for display order)
 * @param problems components that were skipped or read leniently
 */
public record CalendarSnapshot(
        String calendarId,
        String etag,
        Instant fetchedAt,
        ExpansionWindow window,
        List<CalendarEvent> events,
        List<FeedProblem> problems) {

    public CalendarSnapshot {
        Objects.requireNonNull(calendarId, "calendarId");
        Objects.requireNonNull(fetchedAt, "fetchedAt");
        Objects.requireNonNull(window, "window");
        etag = etag == null ? "" : etag;
        events = List.copyOf(events == null ? List.of() : events);
        problems = List.copyOf(problems == null ? List.of() : problems);
    }

    /** Counts instead of contents: short log lines, and no feed URLs (problem sources). */
    @Override
    public String toString() {
        return "CalendarSnapshot[calendarId=" + calendarId + ", etag=" + etag + ", fetchedAt=" + fetchedAt
                + ", window=" + window + ", events=" + events.size() + ", problems=" + problems.size() + "]";
    }
}
