package dev.inkboard.waste.store;

import dev.inkboard.waste.subscription.Subscription;
import java.time.Duration;

/** What widgets and the status need of a subscription: no URL, no secrets. */
public record SubscriptionView(long id, String name, boolean enabled, int refreshHours, int fetchRevision,
        FetchState state) {

    public String sourceId() {
        return Subscription.sourceId(id);
    }

    public Duration maxDataAge() {
        return Subscription.maxDataAge(refreshHours);
    }
}
