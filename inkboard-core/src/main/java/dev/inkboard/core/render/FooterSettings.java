package dev.inkboard.core.render;

import java.util.Locale;
import java.util.Objects;

/**
 * The "last updated" footer of a target's images.
 *
 * @param enabled     footer shown at all (default on)
 * @param corner      where the text sits (default bottom right); top corners reserve the band at
 *                    the top of the page, bottom corners at the bottom
 * @param showBattery append the battery level the device reported (default off)
 */
public record FooterSettings(boolean enabled, Corner corner, boolean showBattery) {

    public static final FooterSettings DEFAULT = new FooterSettings(true, Corner.BOTTOM_RIGHT, false);
    public static final FooterSettings OFF = new FooterSettings(false, Corner.BOTTOM_RIGHT, false);

    public FooterSettings {
        Objects.requireNonNull(corner, "corner");
    }

    /** Corner of the footer text; the API and the database use {@link #id()}. */
    public enum Corner {
        TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT;

        /** {@code "bottom-right"} etc. */
        public String id() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        public boolean top() {
            return this == TOP_LEFT || this == TOP_RIGHT;
        }

        public boolean right() {
            return this == TOP_RIGHT || this == BOTTOM_RIGHT;
        }

        /** The corner of an id, or {@code null} for anything else. */
        public static Corner parse(String id) {
            if (id == null) {
                return null;
            }
            for (Corner corner : values()) {
                if (corner.id().equals(id.strip().toLowerCase(Locale.ROOT))) {
                    return corner;
                }
            }
            return null;
        }
    }
}
