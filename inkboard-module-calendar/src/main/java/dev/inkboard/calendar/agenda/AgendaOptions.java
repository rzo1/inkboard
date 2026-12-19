package dev.inkboard.calendar.agenda;

/**
 * Display options shared by the agenda, today and week queries (widget configuration).
 *
 * @param maxItems   upper bound of shown entries; {@code 0} or less means unlimited. Agenda: in total;
 *                   today and week: per day. Entries beyond the limit are counted, not dropped silently.
 * @param showAllDay include all-day events
 * @param hideEnded  leave out timed events that have already ended at "now"
 */
public record AgendaOptions(int maxItems, boolean showAllDay, boolean hideEnded) {

    /** Unlimited, all-day events shown, ended events hidden. */
    public static final AgendaOptions DEFAULT = new AgendaOptions(0, true, true);

    public boolean limited() {
        return maxItems > 0;
    }
}
