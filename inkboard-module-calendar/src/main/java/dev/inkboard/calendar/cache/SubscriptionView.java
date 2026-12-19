package dev.inkboard.calendar.cache;

import dev.inkboard.calendar.subscription.Subscription;
import dev.inkboard.spi.person.PersonRef;
import java.time.Duration;
import java.util.Objects;

/**
 * A subscription as widgets and the scheduler see it: no URL, no credentials, plus its fetch state.
 * Read with one query from the cache tables, never decrypted.
 *
 * @param tone          the effective gray tone (0..15)
 * @param fetchRevision see {@code Subscription.fetchRevision}
 */
public record SubscriptionView(long id, String name, PersonRef owner, int tone, boolean enabled, int refreshMinutes,
        int fetchRevision, FetchState state) {

    public SubscriptionView {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(state, "state");
    }

    /** {@code calendarId} of this subscription's events. */
    public String calendarId() {
        return Long.toString(id);
    }

    /** How old the data may get before the footer marks it stale: twice the interval, at least 45 minutes. */
    public Duration maxDataAge() {
        Duration interval = Duration.ofMinutes(refreshMinutes);
        Duration twice = interval.multipliedBy(2);
        Duration minimum = Duration.ofMinutes(45);
        return twice.compareTo(minimum) < 0 ? minimum : twice;
    }

    public String sourceId() {
        return Subscription.sourceId(id);
    }
}
