package dev.inkboard.messages.doc;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Character rules of message text, aligned with the {@code TextSanitizer} of the meal plan and
 * TODO modules (same forbidden characters, same notion of "visible"), with the differences a rich
 * text from a WYSIWYG editor needs. In this order:
 *
 * <ol>
 *   <li><b>Rejected</b> (the request fails, the editor already removes them on paste): unpaired
 *       surrogates (invalid UTF-16), bidi embeddings/overrides/isolates/marks (U+202A–202E,
 *       U+2066–2069, U+200E, U+200F, U+061C: Java2D would reorder the rest of the line),
 *       noncharacters (U+FDD0–FDEF, U+xxFFFE/xxFFFF) and private-use characters (no glyph).</li>
 *   <li><b>Line breaks:</b> CR LF and a lone CR become LF; LF is the line break inside a paragraph
 *       (U+2028/U+2029 too).</li>
 *   <li><b>Stripped:</b> every other control character ({@code \p{Cc}}: C0, DEL, C1; a tab becomes
 *       a space first) and invisible format characters ({@code \p{Cf}}: ZWSP, word joiner, BOM, soft
 *       hyphen, ...). Kept: ZWJ and ZWNJ (emoji sequences, scripts) and the tag characters
 *       U+E0020–E007F (subdivision flags); the renderer draws them as part of their grapheme.
 *       Unlike the single-line fields of the other modules, a rich text is mostly pasted, so
 *       stray controls are removed instead of failing the whole save.</li>
 *   <li><b>NFC</b> normalization (an "ä" typed as a + combining diaeresis becomes one character,
 *       which the bundled font has).</li>
 * </ol>
 * Lengths are counted in code points after normalization.
 */
public final class DocumentText {

    private DocumentText() {
    }

    /** A text that breaks the rules of step 1. */
    public static final class InvalidTextException extends IllegalArgumentException {

        private static final long serialVersionUID = 1L;

        public InvalidTextException(String message) {
            super(message);
        }
    }

    /**
     * Applies the rules above.
     *
     * @return the normalized text, possibly empty
     * @throws InvalidTextException for rejected characters
     */
    public static String normalize(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int cp = c;
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    throw new InvalidTextException("contains an unpaired surrogate (invalid UTF-16)");
                }
                cp = Character.toCodePoint(c, text.charAt(i + 1));
                i++;
            } else if (Character.isLowSurrogate(c)) {
                throw new InvalidTextException("contains an unpaired surrogate (invalid UTF-16)");
            }
            if (isBidiControl(cp)) {
                throw new InvalidTextException("contains the bidi control character " + hex(cp));
            }
            if (isNoncharacter(cp)) {
                throw new InvalidTextException("contains the noncharacter " + hex(cp));
            }
            int type = Character.getType(cp);
            if (type == Character.PRIVATE_USE) {
                throw new InvalidTextException("contains the private-use character " + hex(cp));
            }
            if (cp == '\r') {
                out.append('\n');
                if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
            } else if (cp == '\n' || cp == 0x2028 || cp == 0x2029) {
                out.append('\n');
            } else if (cp == '\t') {
                out.append(' ');
            } else if (type == Character.CONTROL) {
                // stripped
                continue;
            } else if (type == Character.FORMAT && !keptFormat(cp)) {
                // stripped: invisible
                continue;
            } else {
                out.appendCodePoint(cp);
            }
        }
        return Normalizer.normalize(out, Normalizer.Form.NFC);
    }

    private static boolean keptFormat(int cp) {
        return cp == 0x200C || cp == 0x200D || (cp >= 0xE0020 && cp <= 0xE007F);
    }

    public static boolean isBidiControl(int cp) {
        return (cp >= 0x202A && cp <= 0x202E) || (cp >= 0x2066 && cp <= 0x2069)
                || cp == 0x200E || cp == 0x200F || cp == 0x061C;
    }

    private static boolean isNoncharacter(int cp) {
        return (cp >= 0xFDD0 && cp <= 0xFDEF) || (cp & 0xFFFE) == 0xFFFE;
    }

    /** Characters the renderer never draws a glyph for (they take part in a grapheme only). */
    public static boolean isIgnorable(int cp) {
        int type = Character.getType(cp);
        return type == Character.FORMAT || isVariationSelector(cp) || type == Character.CONTROL;
    }

    public static boolean isVariationSelector(int cp) {
        return (cp >= 0xFE00 && cp <= 0xFE0F) || (cp >= 0xE0100 && cp <= 0xE01EF) || (cp >= 0x180B && cp <= 0x180F);
    }

    /** Same notion of "visible" as the TextSanitizer of the other modules. */
    public static boolean isVisible(int cp) {
        int type = Character.getType(cp);
        return !Character.isWhitespace(cp) && !Character.isSpaceChar(cp) && type != Character.CONTROL
                && type != Character.FORMAT && type != Character.SURROGATE && type != Character.UNASSIGNED
                && type != Character.PRIVATE_USE && type != Character.NON_SPACING_MARK
                && type != Character.ENCLOSING_MARK && !isVariationSelector(cp) && !rendersBlank(cp);
    }

    private static boolean rendersBlank(int cp) {
        return cp == 0x115F || cp == 0x1160 || cp == 0x180E || (cp >= 0x2000 && cp <= 0x200A)
                || cp == 0x2800 || cp == 0x3000 || cp == 0x3164 || cp == 0xFFA0;
    }

    public static boolean hasVisible(String text) {
        return text.codePoints().anyMatch(DocumentText::isVisible);
    }

    public static int length(String text) {
        return text.codePointCount(0, text.length());
    }

    public static String hex(int cp) {
        return String.format(Locale.ROOT, "U+%04X", cp);
    }
}
