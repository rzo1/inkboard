package dev.inkboard.calendar.agenda;

import dev.inkboard.calendar.model.CalendarEvent;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Pure functions from expanded events to what the calendar widgets show. Deterministic for a given
 * "now", so widget rendering stays testable.
 *
 * <p>Order within a day ({@link #ORDER}): all-day entries first, then by start, then by title
 * (case-insensitive), then calendar id, UID and recurrence id, so equal events never swap places.
 */
public final class AgendaQueries {

    /** Display order of the entries of one day. */
    public static final Comparator<AgendaEntry> ORDER = Comparator
            .comparing((AgendaEntry e) -> !e.allDay())
            .thenComparing(e -> e.event().start().toInstant())
            .thenComparing(e -> e.event().title(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(e -> e.event().title())
            .thenComparing(e -> e.event().calendarId())
            .thenComparing(e -> e.event().uid())
            .thenComparing(e -> e.event().recurrence().recurrenceId());

    private AgendaQueries() {
    }

    /**
     * "Next N days": the days from {@code now}'s date on, in {@code now}'s zone, that have entries.
     * {@code maxItems} limits the entries in total; the remaining ones are counted in
     * {@link AgendaView#hiddenCount()} (and in the day's {@link AgendaDay#hiddenCount()} if the
     * limit is reached within a shown day).
     */
    public static AgendaView upcoming(Collection<CalendarEvent> events, ZonedDateTime now, int days,
            AgendaOptions options) {
        Objects.requireNonNull(now, "now");
        if (days < 1) {
            throw new IllegalArgumentException("days must be at least 1");
        }
        LocalDate first = now.toLocalDate();
        TreeMap<LocalDate, List<AgendaEntry>> byDay =
                collect(events, now.getZone(), first, first.plusDays(days - 1L), options, now);
        int budget = options.limited() ? options.maxItems() : Integer.MAX_VALUE;
        int hiddenTotal = 0;
        List<AgendaDay> result = new ArrayList<>();
        for (var day : byDay.entrySet()) {
            List<AgendaEntry> entries = day.getValue();
            if (entries.isEmpty()) {
                continue;
            }
            int visible = Math.min(budget, entries.size());
            int hidden = entries.size() - visible;
            budget -= visible;
            hiddenTotal += hidden;
            if (visible > 0) {
                result.add(new AgendaDay(day.getKey(), entries.subList(0, visible), hidden));
            }
        }
        return new AgendaView(result, hiddenTotal);
    }

    /** Entries of {@code now}'s date; {@code maxItems} applies to this day. */
    public static AgendaDay today(Collection<CalendarEvent> events, ZonedDateTime now, AgendaOptions options) {
        Objects.requireNonNull(now, "now");
        LocalDate today = now.toLocalDate();
        return limit(today, collect(events, now.getZone(), today, today, options, now).get(today), options);
    }

    /**
     * Monday to Sunday of the week that contains {@code now}'s date, in {@code now}'s zone. Always
     * seven days, also empty ones; {@code maxItems} applies per day.
     */
    public static List<AgendaDay> week(Collection<CalendarEvent> events, ZonedDateTime now, AgendaOptions options) {
        Objects.requireNonNull(now, "now");
        return week(events, now.toLocalDate(), now.getZone(), options, now);
    }

    /**
     * Monday to Sunday of the week that contains {@code anyDay}. Without a "now", nothing counts as
     * ended ({@link AgendaOptions#hideEnded()} is ignored).
     */
    public static List<AgendaDay> week(Collection<CalendarEvent> events, LocalDate anyDay, ZoneId zone,
            AgendaOptions options) {
        return week(events, anyDay, zone, options, null);
    }

    private static List<AgendaDay> week(Collection<CalendarEvent> events, LocalDate anyDay, ZoneId zone,
            AgendaOptions options, ZonedDateTime now) {
        return sevenDays(events, anyDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), zone, options, now);
    }

    /**
     * Today and the six following days (one entry per day, possibly empty), starting at "now"'s local date.
     * {@link AgendaOptions#hideEnded()} applies to "now".
     */
    public static List<AgendaDay> nextSevenDays(Collection<CalendarEvent> events, ZonedDateTime now,
            AgendaOptions options) {
        Objects.requireNonNull(now, "now");
        return sevenDays(events, now.toLocalDate(), now.getZone(), options, now);
    }

    private static List<AgendaDay> sevenDays(Collection<CalendarEvent> events, LocalDate first, ZoneId zone,
            AgendaOptions options, ZonedDateTime now) {
        LocalDate last = first.plusDays(6);
        TreeMap<LocalDate, List<AgendaEntry>> byDay = collect(events, zone, first, last, options, now);
        List<AgendaDay> result = new ArrayList<>(7);
        for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            result.add(limit(day, byDay.get(day), options));
        }
        return result;
    }

    private static AgendaDay limit(LocalDate day, List<AgendaEntry> entries, AgendaOptions options) {
        if (!options.limited() || entries.size() <= options.maxItems()) {
            return new AgendaDay(day, entries, 0);
        }
        return new AgendaDay(day, entries.subList(0, options.maxItems()), entries.size() - options.maxItems());
    }

    /** Entries per day for [first, last], every day present (possibly empty), each list sorted. */
    private static TreeMap<LocalDate, List<AgendaEntry>> collect(Collection<CalendarEvent> events, ZoneId zone,
            LocalDate first, LocalDate last, AgendaOptions options, ZonedDateTime now) {
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(zone, "zone");
        Objects.requireNonNull(options, "options");
        TreeMap<LocalDate, List<AgendaEntry>> byDay = new TreeMap<>();
        for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            byDay.put(day, new ArrayList<>());
        }
        for (CalendarEvent event : events) {
            if (event.allDay() && !options.showAllDay()) {
                continue;
            }
            if (!event.allDay() && options.hideEnded() && now != null
                    && !event.end().toInstant().isAfter(now.toInstant())
                    && !(event.end().equals(event.start()) && event.start().toInstant().equals(now.toInstant()))) {
                continue;
            }
            LocalDate eventFirst = event.firstDay(zone);
            LocalDate eventLast = event.lastDay(zone);
            LocalDate from = eventFirst.isBefore(first) ? first : eventFirst;
            LocalDate to = eventLast.isAfter(last) ? last : eventLast;
            ZonedDateTime start = event.allDay()
                    ? event.startDate().atStartOfDay(zone)
                    : event.start().withZoneSameInstant(zone);
            ZonedDateTime end = event.allDay()
                    ? event.endDate().atStartOfDay(zone)
                    : event.end().withZoneSameInstant(zone);
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
                byDay.get(day).add(new AgendaEntry(event, day, start, end,
                        day.isAfter(eventFirst), day.isBefore(eventLast)));
            }
        }
        byDay.values().forEach(list -> list.sort(ORDER));
        return byDay;
    }
}
