package dev.inkboard.calendar.agenda;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Entries of one local date in display order.
 *
 * @param hiddenCount entries of this day left out because of {@code maxItems} ("+2 more")
 */
public record AgendaDay(LocalDate date, List<AgendaEntry> entries, int hiddenCount) {

    public AgendaDay {
        Objects.requireNonNull(date, "date");
        entries = List.copyOf(entries);
    }

    public boolean isEmpty() {
        return entries.isEmpty() && hiddenCount == 0;
    }
}
