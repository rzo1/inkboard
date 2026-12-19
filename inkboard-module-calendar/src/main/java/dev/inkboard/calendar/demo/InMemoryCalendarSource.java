package dev.inkboard.calendar.demo;

import dev.inkboard.calendar.cache.CalendarSource;
import dev.inkboard.calendar.cache.SubscriptionView;
import dev.inkboard.calendar.model.CalendarEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A {@link CalendarSource} on fixed lists (demo data, gallery, widget tests). Same contract as the
 * database: events of the asked subscriptions that overlap the range, all-day events by their dates.
 */
public final class InMemoryCalendarSource implements CalendarSource {

    private final List<SubscriptionView> subscriptions;
    private final List<CalendarEvent> events;

    public InMemoryCalendarSource(List<SubscriptionView> subscriptions, List<CalendarEvent> events) {
        this.subscriptions = List.copyOf(subscriptions);
        this.events = List.copyOf(events);
    }

    @Override
    public List<SubscriptionView> subscriptions() {
        return subscriptions.stream().sorted(Comparator.comparing(SubscriptionView::name)
                .thenComparingLong(SubscriptionView::id)).toList();
    }

    @Override
    public List<CalendarEvent> events(Collection<Long> subscriptionIds, Instant from, Instant to, ZoneId zone) {
        Set<String> ids = new HashSet<>();
        subscriptionIds.forEach(id -> ids.add(Long.toString(id)));
        return events.stream().filter(event -> ids.contains(event.calendarId())).filter(event -> {
            if (event.allDay()) {
                return event.startDate().atStartOfDay(zone).toInstant().isBefore(to)
                        && event.endDate().atStartOfDay(zone).toInstant().isAfter(from);
            }
            return event.start().toInstant().isBefore(to) && !event.end().toInstant().isBefore(from);
        }).toList();
    }
}
