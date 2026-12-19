package dev.inkboard.messages.doc;

import java.util.Locale;
import java.util.Optional;

/** Horizontal alignment of a paragraph. */
public enum Align {
    LEFT, CENTER, RIGHT;

    /** Value in the JSON document: {@code left | center | right}. */
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<Align> parse(String wire) {
        for (Align align : values()) {
            if (align.wire().equals(wire)) {
                return Optional.of(align);
            }
        }
        return Optional.empty();
    }
}
