package dev.inkboard.waste.config;

import dev.inkboard.waste.type.WasteType;
import java.util.Locale;

/**
 * Display settings of a waste type.
 *
 * @param hidden never shown (widget, preview)
 * @param label  replaces the built-in name in every language, or {@code null}
 */
public record TypeSetting(WasteType type, boolean hidden, String label) {

    public static TypeSetting defaults(WasteType type) {
        return new TypeSetting(type, false, null);
    }

    /** The label to show in {@code locale}. */
    public String label(Locale locale) {
        return label != null && !label.isBlank() ? label : type.label(locale);
    }
}
