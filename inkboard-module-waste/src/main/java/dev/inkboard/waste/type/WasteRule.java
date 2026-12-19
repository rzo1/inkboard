package dev.inkboard.waste.type;

import java.util.List;
import java.util.Objects;

/**
 * One keyword rule: an event whose summary contains {@code keyword} (case-, umlaut- and accent-insensitive, see
 * {@link WasteClassifier#normalize}) is a pickup of {@code type}.
 */
public record WasteRule(String keyword, WasteType type) {

    /** Longest keyword. */
    public static final int MAX_KEYWORD_LENGTH = 60;
    /** Most rules of an installation. */
    public static final int MAX_RULES = 200;

    public WasteRule {
        Objects.requireNonNull(keyword, "keyword");
        Objects.requireNonNull(type, "type");
        if (type == WasteType.OTHER) {
            throw new IllegalArgumentException("'other' is what no rule matches; it cannot be a rule's type");
        }
    }

    /**
     * The rules of a new installation (also seeded by {@code V1__waste.sql}; "reset to defaults" in the web UI).
     * German municipal names of the bins and bags. Keywords match anywhere in the summary, so "Rest" covers
     * "Restmüll", "Restabfall", "Restmülltonne" and the combined "Rest- und Biomüll" (which is also "Bio"). The
     * recyclables keywords are "Wertstoffe" / "Wertstofftonne" / "Wertstoffsack" rather than "Wertstoff", so that
     * "Wertstoffhof geöffnet" (the recycling centre, not a kerbside pickup) stays "Sonstiges".
     */
    public static final List<WasteRule> DEFAULTS = List.of(
            new WasteRule("Rest", WasteType.RESIDUAL),
            new WasteRule("Hausmüll", WasteType.RESIDUAL),
            new WasteRule("Graue Tonne", WasteType.RESIDUAL),
            new WasteRule("Schwarze Tonne", WasteType.RESIDUAL),
            new WasteRule("Bio", WasteType.ORGANIC),
            new WasteRule("Braune Tonne", WasteType.ORGANIC),
            new WasteRule("Papier", WasteType.PAPER),
            new WasteRule("Pappe", WasteType.PAPER),
            new WasteRule("Blaue Tonne", WasteType.PAPER),
            new WasteRule("Gelber Sack", WasteType.PACKAGING),
            new WasteRule("Gelbe Säcke", WasteType.PACKAGING),
            new WasteRule("Gelbe Tonne", WasteType.PACKAGING),
            // not "Wertstoff": it would also match "Wertstoffhof" (the recycling centre's opening days)
            new WasteRule("Wertstoffe", WasteType.PACKAGING),
            new WasteRule("Wertstofftonne", WasteType.PACKAGING),
            new WasteRule("Wertstoffsack", WasteType.PACKAGING),
            new WasteRule("Verpackung", WasteType.PACKAGING),
            new WasteRule("Glas", WasteType.GLASS),
            new WasteRule("Sperrmüll", WasteType.BULKY),
            new WasteRule("Grünschnitt", WasteType.GREEN),
            new WasteRule("Grüngut", WasteType.GREEN),
            new WasteRule("Häckselgut", WasteType.GREEN),
            new WasteRule("Häckseln", WasteType.GREEN),
            new WasteRule("Gartenabfall", WasteType.GREEN),
            new WasteRule("Christbaum", WasteType.GREEN),
            new WasteRule("Weihnachtsbaum", WasteType.GREEN),
            new WasteRule("Schadstoff", WasteType.HAZARDOUS),
            new WasteRule("Problemstoff", WasteType.HAZARDOUS),
            new WasteRule("Sondermüll", WasteType.HAZARDOUS),
            new WasteRule("Giftmobil", WasteType.HAZARDOUS));
}
