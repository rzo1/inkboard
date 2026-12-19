package dev.inkboard.messages.render;

import dev.inkboard.spi.render.Symbol;
import dev.inkboard.messages.doc.DocumentText;
import dev.inkboard.messages.doc.Paragraph;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.Run;
import dev.inkboard.spi.render.Fonts;
import java.awt.Font;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Glyph coverage of the bundled font, per extended grapheme cluster (so "❤\ufe0f", "👍🏽" or a flag is one
 * unit and is replaced as a whole, never split).
 *
 * <p>A cluster is shown
 * <ul>
 *   <li>as text when the font can display every code point of it that is not ignorable
 *       (format characters such as ZWJ and variation selectors are dropped before drawing);</li>
 *   <li>as a vector {@link Symbol} when it is one symbol code point (plus ignorables) with a fallback;</li>
 *   <li>otherwise as the {@link Symbol#PLACEHOLDER}.</li>
 * </ul>
 */
public final class Glyphs {

    /** How one cluster is drawn. */
    public record Glyph(String cluster, String text, Symbol symbol) {

        /** Drawn with the font. */
        public boolean isText() {
            return symbol == null;
        }

        /** Nothing to draw (only ignorable characters). */
        public boolean isEmpty() {
            return symbol == null && text.isEmpty();
        }
    }

    private Glyphs() {
    }

    /** The grapheme clusters of a text, in order. */
    public static List<String> clusters(String text) {
        List<String> clusters = new ArrayList<>();
        BreakIterator iterator = BreakIterator.getCharacterInstance(Locale.ROOT);
        iterator.setText(text);
        int start = iterator.first();
        for (int end = iterator.next(); end != BreakIterator.DONE; start = end, end = iterator.next()) {
            clusters.add(text.substring(start, end));
        }
        return clusters;
    }

    /** How a cluster is drawn with this font. */
    public static Glyph classify(String cluster, Font font) {
        StringBuilder visible = new StringBuilder(cluster.length());
        boolean displayable = true;
        int count = 0;
        int single = -1;
        int marks = 0;
        for (int i = 0; i < cluster.length(); ) {
            int cp = cluster.codePointAt(i);
            i += Character.charCount(cp);
            if (DocumentText.isIgnorable(cp)) {
                continue;
            }
            // as the parser: at most a few combining marks per cluster are drawn (no "zalgo" towers),
            // also for documents that did not come through the parser
            if (dev.inkboard.messages.doc.DocumentParser.isCombiningMark(cp)
                    && ++marks > dev.inkboard.messages.doc.DocumentParser.MAX_COMBINING_MARKS) {
                continue;
            }
            visible.appendCodePoint(cp);
            count++;
            single = cp;
            if (!font.canDisplay(cp)) {
                displayable = false;
            }
        }
        if (displayable) {
            return new Glyph(cluster, visible.toString(), null);
        }
        if (count == 1) {
            Symbol symbol = Symbol.of(single).orElse(Symbol.PLACEHOLDER);
            return new Glyph(cluster, "", symbol);
        }
        return new Glyph(cluster, "", Symbol.PLACEHOLDER);
    }

    /**
     * The clusters of a document that the renderer replaces by the placeholder, in order of first
     * appearance, without duplicates (for the editor's warning).
     */
    public static List<String> unsupported(RichDocument document, Fonts fonts) {
        Set<String> result = new LinkedHashSet<>();
        Font regular = fonts.regular(12f);
        Font bold = fonts.bold(12f);
        for (Paragraph paragraph : document.paragraphs()) {
            for (Run run : paragraph.runs()) {
                for (String cluster : clusters(run.text())) {
                    Glyph glyph = classify(cluster, run.bold() ? bold : regular);
                    if (glyph.symbol() == Symbol.PLACEHOLDER) {
                        result.add(cluster);
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    /** The clusters that are drawn as vector symbols (♥ ★ ☀ ...), in order of first appearance. */
    public static List<String> substituted(RichDocument document, Fonts fonts) {
        Set<String> result = new LinkedHashSet<>();
        Font regular = fonts.regular(12f);
        Font bold = fonts.bold(12f);
        for (Paragraph paragraph : document.paragraphs()) {
            for (Run run : paragraph.runs()) {
                for (String cluster : clusters(run.text())) {
                    Glyph glyph = classify(cluster, run.bold() ? bold : regular);
                    if (glyph.symbol() != null && glyph.symbol() != Symbol.PLACEHOLDER) {
                        result.add(cluster);
                    }
                }
            }
        }
        return List.copyOf(result);
    }
}
