package dev.inkboard.mealplan.widget;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shortens text to a number of user-perceived characters (extended grapheme clusters, {@code \X})
 * with a trailing "…". Never splits a surrogate pair, a base letter from its combining accent, a ZWJ
 * emoji sequence or a flag.
 */
public final class TextEllipsis {

    public static final String ELLIPSIS = "…";

    private static final Pattern GRAPHEME = Pattern.compile("\\X");

    private TextEllipsis() {
    }

    /**
     * @param maxLength maximum grapheme clusters of the result including the ellipsis; 0 = unlimited
     * @return the text unchanged if it fits, otherwise its first {@code maxLength - 1} grapheme clusters
     *         (trailing spaces and separators dropped) plus "…"
     */
    public static String truncate(String text, int maxLength) {
        if (text == null || maxLength <= 0) {
            return text;
        }
        // constant extra memory: only the end of cluster number maxLength - 1 is kept, and the scan stops
        // at cluster maxLength + 1 or at the end of the text, whichever comes first
        int count = 0;
        int cut = 0;
        Matcher m = GRAPHEME.matcher(text);
        while (count <= maxLength && m.find()) {
            count++;
            if (count == maxLength - 1) {
                cut = m.end();
            }
        }
        if (count <= maxLength) {
            return text; // fits
        }
        if (maxLength == 1) {
            return ELLIPSIS;
        }
        while (cut > 0 && isTrailingJunk(text.charAt(cut - 1))) {
            cut--; // junk characters are single-char clusters, so cut stays on a cluster boundary
        }
        return text.substring(0, cut) + ELLIPSIS;
    }

    private static boolean isTrailingJunk(char c) {
        return Character.isWhitespace(c) || c == ',' || c == ';' || c == ':' || c == '-' || c == '/' || c == '(';
    }
}
