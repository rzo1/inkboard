package dev.inkboard.calendar.subscription;

import java.util.Optional;

/** How a subscription is fetched. */
public enum SubscriptionKind {

    /** A CalDAV calendar collection, {@code REPORT calendar-query} with Basic auth (mailcow/SOGo). */
    CALDAV("caldav"),
    /** A plain iCalendar URL (optionally with Basic auth), conditional GET. */
    ICS("ics");

    private final String wireName;

    SubscriptionKind(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static Optional<SubscriptionKind> parse(String text) {
        for (SubscriptionKind kind : values()) {
            if (kind.wireName.equals(text)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }
}
