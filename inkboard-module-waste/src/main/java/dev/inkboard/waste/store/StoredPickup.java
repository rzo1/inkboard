package dev.inkboard.waste.store;

import java.time.LocalDate;

/** A cached pickup of a subscription. */
public record StoredPickup(long subscriptionId, LocalDate date, String summary) {
}
