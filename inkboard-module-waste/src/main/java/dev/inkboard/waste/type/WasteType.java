package dev.inkboard.waste.type;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.waste.widget.WasteMessages;
import java.util.Locale;
import java.util.Optional;

/**
 * The waste types Inkboard knows. The set is fixed because every type has its own self-drawn icon
 * ({@code WasteIcons}); which event belongs to which type is configurable (keyword rules), and a type can be hidden
 * or relabeled in the web UI. {@link #OTHER} collects events no rule matches; they keep their raw summary as label.
 * The declaration order is the display order within a day.
 */
public enum WasteType {
    RESIDUAL("residual"),
    ORGANIC("organic"),
    PAPER("paper"),
    PACKAGING("packaging"),
    GLASS("glass"),
    BULKY("bulky"),
    GREEN("green"),
    HAZARDOUS("hazardous"),
    OTHER("other");

    private final String id;

    WasteType(String id) {
        this.id = id;
    }

    /**
     * Whether this type is put out on the kerb for the pickup, i.e. whether the widget's "put it out" banner applies.
     * Hazardous waste is handed in in person at the collection vehicle's stop and must never be left on the street;
     * {@link #OTHER} is whatever no rule matched (for example the recycling centre's opening days), so it is no
     * instruction to put anything out either.
     */
    public boolean kerbside() {
        return this != HAZARDOUS && this != OTHER;
    }

    /** Stable id of the API, the database and widget configurations. */
    public String id() {
        return id;
    }

    /** "Gelber Sack" / "Packaging (yellow bag)". */
    public LocalizedText label() {
        return WasteMessages.text("type." + id);
    }

    public String label(Locale locale) {
        return WasteMessages.get(locale, "type." + id);
    }

    /**
     * The whole shorter name for narrow widgets, where the icon carries the meaning: "Gelb" / "Yellow" for the
     * yellow bag, "Rest" / "Residual" for residual waste. Never a cut word.
     */
    public String shortLabel(Locale locale) {
        return WasteMessages.get(locale, "type.short." + id);
    }

    /** {@link #shortLabel(Locale)} in both languages ("Gelb" / "Yellow"), for the web UI. */
    public LocalizedText shortLabelText() {
        return WasteMessages.text("type.short." + id);
    }

    public static Optional<WasteType> parse(String id) {
        if (id == null) {
            return Optional.empty();
        }
        for (WasteType type : values()) {
            if (type.id.equals(id.strip().toLowerCase(Locale.ROOT))) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}
