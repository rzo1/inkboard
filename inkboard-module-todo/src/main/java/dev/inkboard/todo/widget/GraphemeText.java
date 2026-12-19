package dev.inkboard.todo.widget;

import dev.inkboard.spi.render.TextPainter;
import java.awt.FontMetrics;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pixel-based wrapping and shortening of titles that never splits a user-perceived character
 * (extended grapheme cluster, {@code \X}): accents, ZWJ emoji sequences and flags stay whole, also
 * at an ellipsis and when an over-long word has to be broken. Both entry points first reduce the text to
 * what the font can draw ({@link TextPainter#displayable}: no tofu boxes for "✓ Müll raus").
 */
final class GraphemeText {

    static final String ELLIPSIS = "…";
    private static final Pattern GRAPHEME = Pattern.compile("\\X");

    private GraphemeText() {
    }

    /** The grapheme clusters of a text, in order. */
    static List<String> clusters(String text) {
        List<String> clusters = new ArrayList<>();
        Matcher matcher = GRAPHEME.matcher(text);
        while (matcher.find()) {
            clusters.add(matcher.group());
        }
        return clusters;
    }

    /** The longest prefix (whole clusters) of {@code text} plus "…" that fits; the text itself if it fits. */
    static String ellipsize(String text, FontMetrics metrics, int maxWidth) {
        return TextPainter.shorten(text, metrics, maxWidth);
    }

    /**
     * Wraps at spaces into at most {@code maxLines} lines of at most {@code width} pixels with the SPI's
     * hyphenating wrap ({@link TextPainter#wrap(String, FontMetrics, int, boolean)}): a word that is wider
     * than a line breaks after one of its hyphens or slashes, else between clusters with an added "-"
     * ("Steuererklä-" / "rung"). If the text needs more lines, the last line ends with "…" (never "-…").
     */
    static List<String> wrap(String text, FontMetrics metrics, int width, int maxLines) {
        return wrap(text, metrics, width, maxLines, Locale.GERMAN);
    }

    /** Like {@link #wrap(String, FontMetrics, int, int)}, hyphenating in the language of {@code locale}. */
    static List<String> wrap(String text, FontMetrics metrics, int width, int maxLines, Locale locale) {
        List<String> wrapped = new ArrayList<>();
        for (String line : TextPainter.wrap(TextPainter.displayable(text, metrics.getFont()).strip(), metrics, width,
                locale)) {
            if (!line.isEmpty() || wrapped.isEmpty()) {
                wrapped.add(line);
            }
        }
        if (wrapped.size() <= maxLines) {
            return wrapped;
        }
        List<String> lines = new ArrayList<>(wrapped.subList(0, maxLines));
        // "Steuererklä…" instead of "Steuererklä-…", "vergessen…" instead of "vergessen.…"
        String shortened = TextPainter.truncated(lines.getLast(), metrics, width);
        lines.set(lines.size() - 1, shortened.isEmpty() ? ELLIPSIS : shortened);
        return lines;
    }
}
