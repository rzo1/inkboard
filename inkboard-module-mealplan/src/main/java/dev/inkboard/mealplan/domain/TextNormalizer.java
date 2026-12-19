package dev.inkboard.mealplan.domain;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Search key for meal texts: lower case (locale independent), German umlauts spelled out
 * (ä=ae, ö=oe, ü=ue, ß=ss), other diacritics removed (é=e), whitespace runs collapsed to one space,
 * trimmed. So "Käsespätzle", "KAESESPAETZLE" and "  käse spätzle " → "kaesespaetzle" /
 * "kaese spaetzle".
 */
public final class TextNormalizer {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");

    private TextNormalizer() {
    }

    public static String normalize(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        // NFC first, so a decomposed "a" + U+0308 is seen as "ä" and spelled out like the composed form.
        String s = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case 'ä' -> sb.append("ae");
                case 'ö' -> sb.append("oe");
                case 'ü' -> sb.append("ue");
                case 'ß', 'ẞ' -> sb.append("ss");
                default -> sb.append(c);
            }
        }
        String folded = MARKS.matcher(Normalizer.normalize(sb, Normalizer.Form.NFD)).replaceAll("");
        return WHITESPACE.matcher(folded).replaceAll(" ").strip();
    }
}
