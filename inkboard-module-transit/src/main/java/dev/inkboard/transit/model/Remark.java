package dev.inkboard.transit.model;

import java.util.Objects;

/**
 * A text attached to a departure.
 *
 * @param kind  what kind of text this is (the widget decides what to show)
 * @param title short text, never blank
 * @param text  long text without markup; may equal {@code title}
 */
public record Remark(Kind kind, String title, String text) {

    public enum Kind {
        /** Disruption or service message (EFA {@code infos}, DB disruptions and notes). */
        DISRUPTION,
        /** Real-time hint such as a delay reason (EFA {@code RTIncidentCall}, DB cause codes). */
        REALTIME,
        /** Static attribute such as "WLAN verfügbar". */
        ATTRIBUTE
    }

    public Remark {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(title, "title");
        if (title.isBlank()) {
            throw new IllegalArgumentException("title must not be blank");
        }
        text = text == null || text.isBlank() ? title : text;
    }
}
