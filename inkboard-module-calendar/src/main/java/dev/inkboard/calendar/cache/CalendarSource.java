package dev.inkboard.calendar.cache;

import dev.inkboard.calendar.model.CalendarEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;

/**
 * What the calendar widgets read: the subscriptions with their fetch state and the cached events.
 * Implementations read local data only (the database), never the network, and never wait for a
 * refresh.
 */
public interface CalendarSource {

    /** All subscriptions, by name. */
    List<SubscriptionView> subscriptions();

    /**
     * Cached events of the given subscriptions that overlap [{@code from}, {@code to}), as seen in
     * {@code zone} (timed events at their instant, all-day events on their dates).
     */
    List<CalendarEvent> events(Collection<Long> subscriptionIds, Instant from, Instant to, ZoneId zone);
}
