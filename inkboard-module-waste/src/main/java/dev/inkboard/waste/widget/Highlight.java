package dev.inkboard.waste.widget;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

/**
 * "Put it out": the evening before a pickup from {@code eveningFrom} until midnight, and the pickup day itself until
 * {@code morningUntil}.
 *
 * <p>Compared in the target's local wall time (the same rule as the playlist's time windows): a boundary that falls
 * into a DST gap takes effect at the first instant after the gap, and in the repeated hour of the autumn change the
 * window is open in both passes. A pickup day is a calendar date, so the evening before is the evening of the date
 * before, whatever the clocks do.
 *
 * <p>Only {@linkplain dev.inkboard.waste.type.WasteType#kerbside() kerbside} types are put out: the banner's day
 * holds only those items, and a day with nothing kerbside (only hazardous waste or "Sonstiges") raises no banner.
 * Neither does a drop-off point, bring bank or opening day that names a kerbside material ("Glas, Depotcontainer",
 * "Grüngutplatz geöffnet"): such items are not {@linkplain UpcomingPickups.Item#putOut put out}.
 *
 * @param when  evening before or morning of the pickup day
 * @param day   the pickup day with what to put out
 */
public record Highlight(When when, UpcomingPickups.Day day) {

    /** Which part of the window is open. */
    public enum When { EVENING, MORNING }

    /**
     * @param days         pickup days in order (at least today and tomorrow, if there are pickups then)
     * @param now          the target's local date and time
     * @param eveningFrom  start of the window on the day before
     * @param morningUntil end of the window on the pickup day ({@code 00:00}: no morning part)
     * @return the window that is open, with {@link #day()} reduced to the kerbside items of that day
     */
    public static Optional<Highlight> at(List<UpcomingPickups.Day> days, LocalDateTime now, LocalTime eveningFrom,
            LocalTime morningUntil) {
        LocalTime time = now.toLocalTime();
        for (UpcomingPickups.Day all : days) {
            List<UpcomingPickups.Item> kerbside = all.items().stream().filter(UpcomingPickups.Item::putOut).toList();
            if (kerbside.isEmpty()) {
                continue;
            }
            UpcomingPickups.Day day = new UpcomingPickups.Day(all.date(), kerbside);
            if (day.date().equals(now.toLocalDate()) && time.isBefore(morningUntil)) {
                return Optional.of(new Highlight(When.MORNING, day));
            }
            if (day.date().equals(now.toLocalDate().plusDays(1)) && !time.isBefore(eveningFrom)) {
                return Optional.of(new Highlight(When.EVENING, day));
            }
        }
        return Optional.empty();
    }
}
