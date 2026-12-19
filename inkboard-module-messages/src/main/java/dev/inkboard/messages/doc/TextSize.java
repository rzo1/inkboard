package dev.inkboard.messages.doc;

import java.util.Optional;

/**
 * Relative text size of a run. The renderer multiplies the base size of the widget (which it scales
 * down to fit) by {@link #factor()}, so the proportions between the sizes always stay the same.
 */
public enum TextSize {
    S("S", 0.75),
    M("M", 1.0),
    L("L", 1.4),
    XL("XL", 1.9);

    private final String wire;
    private final double factor;

    TextSize(String wire, double factor) {
        this.wire = wire;
        this.factor = factor;
    }

    /** Value in the JSON document: {@code S | M | L | XL}. */
    public String wire() {
        return wire;
    }

    public double factor() {
        return factor;
    }

    public static Optional<TextSize> parse(String wire) {
        for (TextSize size : values()) {
            if (size.wire.equals(wire)) {
                return Optional.of(size);
            }
        }
        return Optional.empty();
    }
}
