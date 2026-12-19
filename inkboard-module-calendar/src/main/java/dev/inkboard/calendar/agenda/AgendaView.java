package dev.inkboard.calendar.agenda;

import java.util.List;

/**
 * Result of the "next N days" query: only days with visible entries, in date order.
 *
 * @param hiddenCount all entries left out because of {@code maxItems}, over all days
 */
public record AgendaView(List<AgendaDay> days, int hiddenCount) {

    public AgendaView {
        days = List.copyOf(days);
    }
}
