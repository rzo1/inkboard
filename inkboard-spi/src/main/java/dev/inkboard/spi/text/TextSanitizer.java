package dev.inkboard.spi.text;

/**
 * Validation and normalization of user-entered text that modules store and render on the Kindle (todo
 * titles and notes, meal texts, slot names, ...). One rule set for every module (moved here from the
 * TODO module in M6; the meal plan module uses it since the M6 merge).
 *
 * <p>Rules:
 * <ul>
 *   <li>Unpaired surrogates are rejected.</li>
 *   <li>Control characters ({@code \p{Cc}}, C0, DEL and C1) are rejected, with two exceptions.
 *       Single-line fields: tab, LF and CR are ordinary whitespace and collapse to one space (a pasted
 *       line break in a title is not an attack, and rejecting it would only annoy). Multi-line fields:
 *       tab and LF are kept, CR LF and lone CR become LF (browsers submit textareas with CR LF).</li>
 *   <li>Leading and trailing whitespace, Unicode separators and format characters ({@code \p{Cf}}:
 *       ZWSP, WJ, BOM, ...) are stripped. Format characters inside the text stay (ZWJ is needed by
 *       emoji sequences).</li>
 *   <li>Rejected anywhere in the text: bidi embeddings, overrides, isolates and marks (U+202A–202E,
 *       U+2066–2069, U+200E, U+200F, U+061C; Java2D would reorder the rest of the line), noncharacters
 *       (U+FDD0–FDEF and every U+xxFFFE/U+xxFFFF) and private-use characters (no glyph in the bundled
 *       font, tofu on the Kindle).</li>
 *   <li>At least one visible character is required: not whitespace, separator, control or format, not a
 *       combining mark or variation selector alone, not unassigned, and not one of the characters that
 *       render blank (U+115F, U+1160, U+180E, U+2000–200A, U+2800, U+3000, U+3164, U+FFA0).</li>
 *   <li>Lengths are counted in code points after normalization.</li>
 * </ul>
 */
public final class TextSanitizer {

    private TextSanitizer() {
    }

    /**
     * One line: every run of whitespace / separators (including line breaks) becomes one space.
     *
     * @throws IllegalArgumentException if empty, invisible, too long, or containing forbidden characters
     */
    public static String singleLine(String text, String field, int maxLength) {
        if (text == null) {
            throw new IllegalArgumentException(field + " must not be empty");
        }
        checkCharacters(text, field, false);
        StringBuilder sb = new StringBuilder(text.length());
        boolean pendingSpace = false;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (isSpace(cp)) {
                pendingSpace = true;
                continue;
            }
            if (pendingSpace && !sb.isEmpty()) {
                sb.append(' ');
            }
            pendingSpace = false;
            sb.appendCodePoint(cp);
        }
        String s = trim(sb.toString());
        requireVisible(s, field);
        requireMaxLength(s, field, maxLength);
        return s;
    }

    /**
     * Multi-line, optional: keeps tab and line feed, normalizes CR LF / CR to LF, trims the whole text.
     *
     * @return the text, or {@code null} if it is {@code null}, blank or invisible
     * @throws IllegalArgumentException if too long or containing forbidden characters
     */
    public static String multiLineOptional(String text, String field, int maxLength) {
        if (text == null) {
            return null;
        }
        String s = text.replace("\r\n", "\n").replace('\r', '\n');
        checkCharacters(s, field, true);
        s = trim(s);
        if (!hasVisible(s)) {
            return null;
        }
        requireMaxLength(s, field, maxLength);
        return s;
    }

    private static void checkCharacters(String s, String field, boolean multiLine) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int cp = c;
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) {
                    throw new IllegalArgumentException(field + " contains an unpaired surrogate");
                }
                cp = Character.toCodePoint(c, s.charAt(i + 1));
                i++;
            } else if (Character.isLowSurrogate(c)) {
                throw new IllegalArgumentException(field + " contains an unpaired surrogate");
            }
            if (isBidiControl(cp)) {
                throw new IllegalArgumentException(field + " contains the bidi control " + hex(cp));
            }
            if (isNoncharacter(cp)) {
                throw new IllegalArgumentException(field + " contains the noncharacter " + hex(cp));
            }
            if (Character.getType(cp) == Character.PRIVATE_USE) {
                throw new IllegalArgumentException(field + " contains the private-use character " + hex(cp));
            }
            if (Character.getType(cp) == Character.CONTROL) {
                boolean allowed = multiLine ? c == '\n' || c == '\t' : c == '\n' || c == '\t' || c == '\r';
                if (!allowed) {
                    throw new IllegalArgumentException(field + " contains the control character " + hex(cp));
                }
            }
        }
    }

    private static boolean isSpace(int cp) {
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp);
    }

    private static boolean isTrimmable(int cp) {
        return isSpace(cp) || Character.getType(cp) == Character.FORMAT;
    }

    private static boolean isVisible(int cp) {
        int type = Character.getType(cp);
        return !isSpace(cp) && type != Character.CONTROL && type != Character.FORMAT
                && type != Character.SURROGATE && type != Character.UNASSIGNED
                && type != Character.PRIVATE_USE && type != Character.NON_SPACING_MARK
                && type != Character.ENCLOSING_MARK && !isVariationSelector(cp) && !rendersBlank(cp);
    }

    private static boolean isBidiControl(int cp) {
        return (cp >= 0x202A && cp <= 0x202E) || (cp >= 0x2066 && cp <= 0x2069)
                || cp == 0x200E || cp == 0x200F || cp == 0x061C;
    }

    private static boolean isNoncharacter(int cp) {
        return (cp >= 0xFDD0 && cp <= 0xFDEF) || (cp & 0xFFFE) == 0xFFFE;
    }

    private static boolean isVariationSelector(int cp) {
        return (cp >= 0xFE00 && cp <= 0xFE0F) || (cp >= 0xE0100 && cp <= 0xE01EF) || (cp >= 0x180B && cp <= 0x180F);
    }

    /** Letters and symbols that fonts draw as nothing (Hangul fillers, Braille blank, wide spaces, ...). */
    private static boolean rendersBlank(int cp) {
        return cp == 0x115F || cp == 0x1160 || cp == 0x180E || (cp >= 0x2000 && cp <= 0x200A)
                || cp == 0x2800 || cp == 0x3000 || cp == 0x3164 || cp == 0xFFA0;
    }

    private static String hex(int cp) {
        return String.format(java.util.Locale.ROOT, "U+%04X", cp);
    }

    private static String trim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isTrimmable(s.codePointAt(start))) {
            start += Character.charCount(s.codePointAt(start));
        }
        while (end > start && isTrimmable(s.codePointBefore(end))) {
            end -= Character.charCount(s.codePointBefore(end));
        }
        return s.substring(start, end);
    }

    private static boolean hasVisible(String s) {
        return s.codePoints().anyMatch(TextSanitizer::isVisible);
    }

    private static void requireVisible(String s, String field) {
        if (!hasVisible(s)) {
            throw new IllegalArgumentException(field + " must not be empty");
        }
    }

    private static void requireMaxLength(String s, String field, int maxLength) {
        if (s.codePointCount(0, s.length()) > maxLength) {
            throw new IllegalArgumentException(field + " longer than " + maxLength + " characters");
        }
    }
}
