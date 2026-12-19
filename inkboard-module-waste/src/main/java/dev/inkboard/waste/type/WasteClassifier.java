package dev.inkboard.waste.type;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Maps an event summary to waste types with the keyword rules. A keyword matches anywhere in the summary (a
 * substring, also inside a word: "Papier" matches "Altpapier"). A summary may name several types ("Rest- und
 * Biomüll", "Papier + Gelber Sack"): every rule whose keyword occurs counts. A summary no rule matches is
 * {@link WasteType#OTHER}.
 *
 * <p>Matching is case-, umlaut- and accent-insensitive: both sides are {@linkplain #normalize normalized} (lower
 * case, {@code ä→ae ö→oe ü→ue ß→ss}, other accents removed, every run of non-letters and non-digits one space), so
 * "GELBE SÄCKE", "Gelbe Saecke" and "gelbe-säcke" all match the keyword "Gelbe Säcke". A second, {@linkplain
 * #loose loose} comparison folds the spelled-out umlauts to their base letter on both sides ({@code ae→a oe→o
 * ue→u}), so ASCII exports that simply drop the dots ("Sperrmull", "Grunschnitt") match as well.
 *
 * <p>Compound words are matched independently of spaces and hyphens: a keyword of at least {@value
 * #MIN_COMPACT_LENGTH} letters (without spaces) also matches when both sides are compared with all spaces removed,
 * so "Wertstofftonne" matches "Wertstoff-Tonne" and "Wertstoff Tonne", and "Gelbe Tonne" matches "Gelbetonne".
 * Short keywords ("Rest", "Bio", "Glas") are excluded, because across a word boundary they would match by accident.
 *
 * <p>Independently of the type, {@link #dropOff} tells whether a summary describes a drop-off point, a bring bank or
 * opening hours rather than a kerbside pickup ("Glas, Depotcontainer", "Glascontainer-Leerung", "Wertstoffhof:
 * Annahme Grünschnitt", "Grüngutplatz geöffnet"). Such an event keeps its type (icon and label in the list), but it
 * is no instruction to put anything out. Immutable, thread-safe.
 */
public final class WasteClassifier {

    /** Shortest keyword (letters and digits only) that is also matched with spaces removed. */
    static final int MIN_COMPACT_LENGTH = 6;

    /** {@code compactNeedle}/{@code looseCompactNeedle} are {@code null} for keywords shorter than the minimum. */
    private record Compiled(String needle, String looseNeedle, String compactNeedle, String looseCompactNeedle,
            WasteType type) {
    }

    private final List<Compiled> rules;

    public WasteClassifier(List<WasteRule> rules) {
        List<Compiled> compiled = new ArrayList<>();
        for (WasteRule rule : rules) {
            String needle = normalize(rule.keyword()).strip();
            if (!needle.isEmpty()) {
                String compact = compact(needle);
                boolean longEnough = compact.length() >= MIN_COMPACT_LENGTH;
                compiled.add(new Compiled(needle, loose(needle), longEnough ? compact : null,
                        longEnough ? compact(loose(needle)) : null, rule.type()));
            }
        }
        this.rules = List.copyOf(compiled);
    }

    /** The types of a summary in declaration order; {@code {OTHER}} if no rule matches. */
    public Set<WasteType> types(String summary) {
        String normalized = normalize(summary == null ? "" : summary);
        String haystack = " " + normalized + " ";
        String looseHaystack = " " + loose(normalized) + " ";
        String compactHaystack = compact(normalized);
        String looseCompactHaystack = compact(loose(normalized));
        Set<WasteType> types = EnumSet.noneOf(WasteType.class);
        for (Compiled rule : rules) {
            if (haystack.contains(rule.needle()) || looseHaystack.contains(rule.looseNeedle())
                    || (rule.compactNeedle() != null && (compactHaystack.contains(rule.compactNeedle())
                            || looseCompactHaystack.contains(rule.looseCompactNeedle())))) {
                types.add(rule.type());
            }
        }
        if (types.isEmpty()) {
            types.add(WasteType.OTHER);
        }
        return types;
    }

    /**
     * Markers of a drop-off point, bring bank or opening hours, compared on the {@linkplain #compact compact},
     * {@linkplain #loose loose} form of the summary (so "Wertstoff-Hof", "Sammel Stelle" and "geoffnet" match too).
     */
    static final List<String> DROP_OFF_MARKERS = List.of(
            "depotcontainer", "glascontainer", "altkleidercontainer", "containerstandort", "containerplatz",
            "wertstoffhof", "wertstoffinsel", "wertstoffzentrum", "recyclinghof", "recyclingzentrum",
            "entsorgungszentrum", "kompostanlage", "kompostwerk", "deponie", "umladestation",
            "sammelstelle", "sammelplatz", "annahmestelle", "annahme", "anlieferung", "abgabe", "ausgabe",
            "geoeffnet", "oeffnungszeit").stream()
            .map(marker -> compact(loose(normalize(marker)))).toList();

    /** Last part of a compound word that names a place one brings things to ("Grüngutplatz", "Häckselplätze"). */
    private static final List<String> DROP_OFF_WORD_ENDINGS = List.of("platz", "plaetze", "platze");

    /**
     * Whether {@code summary} describes a drop-off point, a bring bank or opening hours (see {@link
     * #DROP_OFF_MARKERS}): such an event is listed with its type but raises no "put it out" banner. Fixed markers,
     * not a configurable rule: they describe the kind of event, not a waste type.
     */
    public boolean dropOff(String summary) {
        return isDropOff(summary);
    }

    /** {@link #dropOff} without an instance (the markers do not depend on the rules). */
    public static boolean isDropOff(String summary) {
        String normalized = normalize(summary == null ? "" : summary);
        if (normalized.isEmpty()) {
            return false;
        }
        for (String word : normalized.split(" ")) {
            for (String ending : DROP_OFF_WORD_ENDINGS) {
                if (word.endsWith(ending)) {
                    return true;
                }
            }
        }
        String looseCompact = compact(loose(normalized));
        for (String marker : DROP_OFF_MARKERS) {
            if (looseCompact.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    /** A normalized text without its spaces. */
    static String compact(String normalized) {
        return normalized.replace(" ", "");
    }

    /**
     * The second key for umlauts written without dots: {@code ae→a, oe→o, ue→u} on an already {@linkplain #normalize
     * normalized} text (the same fold as the weather station search). Applied to keyword and summary alike.
     */
    static String loose(String normalized) {
        return normalized.replace("ae", "a").replace("oe", "o").replace("ue", "u");
    }

    /**
     * Lower case, German umlauts transliterated ({@code ä→ae}, {@code ß→ss}), other diacritics removed, every run of
     * characters that are neither letters nor digits one space.
     */
    public static String normalize(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String lower = text.toLowerCase(Locale.ROOT)
                .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
                // decomposed umlauts (a + U+0308) as some feeds send them
                .replace("a\u0308", "ae").replace("o\u0308", "oe").replace("u\u0308", "ue");
        String decomposed = Normalizer.normalize(lower, Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder(decomposed.length());
        boolean space = false;
        for (int i = 0; i < decomposed.length(); ) {
            int cp = decomposed.codePointAt(i);
            i += Character.charCount(cp);
            int category = Character.getType(cp);
            if (category == Character.NON_SPACING_MARK || category == Character.ENCLOSING_MARK
                    || category == Character.COMBINING_SPACING_MARK) {
                continue;
            }
            if (Character.isLetterOrDigit(cp)) {
                if (space && !out.isEmpty()) {
                    out.append(' ');
                }
                space = false;
                out.appendCodePoint(cp);
            } else {
                space = true;
            }
        }
        return out.toString();
    }
}
