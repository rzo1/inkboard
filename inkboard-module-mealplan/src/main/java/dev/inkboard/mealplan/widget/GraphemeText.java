package dev.inkboard.mealplan.widget;

import dev.inkboard.spi.render.TextPainter;
import java.awt.FontMetrics;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fitting text into pixels without ever splitting a user-perceived character (extended grapheme
 * cluster, {@code \X}): an accent stays on its letter, a ZWJ emoji sequence or a flag stays whole.
 * The pixel counterpart of {@link TextEllipsis} (which limits the number of characters). Both entry
 * points first reduce the text to what the font can draw ({@link TextPainter#displayable}: no tofu boxes
 * for emoji such as "🍝 Spaghetti").
 */
public final class GraphemeText {

    public static final String ELLIPSIS = TextEllipsis.ELLIPSIS;

    private static final Pattern GRAPHEME = Pattern.compile("\\X");

    private GraphemeText() {
    }

    /**
     * The text, or its longest grapheme prefix plus "…" that is at most {@code maxWidth} wide ("" if not even "…"
     * fits): the SPI's {@link TextPainter#shorten}.
     */
    public static String ellipsize(String text, FontMetrics metrics, int maxWidth) {
        return TextPainter.shorten(text, metrics, maxWidth);
    }

    /**
     * Breaks a single-line text into at most {@code maxLines} lines of at most {@code maxWidth}
     * pixels: at spaces, and inside a word that is too long for a line of its own only between
     * grapheme clusters. If the text needs more lines, the last line ends with "…".
     */
    public static List<String> wrap(String text, FontMetrics metrics, int maxWidth, int maxLines) {
        List<String> lines = new ArrayList<>();
        if (text == null || maxLines < 1 || maxWidth < 1) {
            return lines;
        }
        String rest = TextPainter.displayable(text, metrics.getFont()).strip();
        while (!rest.isEmpty()) {
            if (lines.size() == maxLines - 1) {
                lines.add(ellipsize(rest, metrics, maxWidth));
                return lines;
            }
            int end = lineEnd(rest, metrics, maxWidth);
            lines.add(rest.substring(0, end).stripTrailing());
            rest = rest.substring(end).stripLeading();
        }
        return lines;
    }

    /**
     * Like {@link #wrap(String, FontMetrics, int, int)}, but a word that does not fit is hyphenated in the
     * language of {@code locale} ({@link TextPainter#wrap(String, FontMetrics, int, Locale)}: "Kartoffel-" /
     * "suppe", never "Kartoffels" / "uppe"); if the text needs more lines, the last allowed line ends with "…"
     * (no "-…" or ".…").
     */
    public static List<String> wrap(String text, FontMetrics metrics, int maxWidth, int maxLines, Locale locale) {
        List<String> lines = new ArrayList<>();
        if (text == null || maxLines < 1 || maxWidth < 1) {
            return lines;
        }
        String shown = TextPainter.displayable(text, metrics.getFont()).strip();
        if (shown.isEmpty()) {
            return lines;
        }
        for (String line : TextPainter.wrap(shown, metrics, maxWidth, locale)) {
            if (!line.isEmpty()) {
                lines.add(line);
            }
        }
        if (lines.size() <= maxLines) {
            return lines;
        }
        List<String> cut = new ArrayList<>(lines.subList(0, maxLines));
        String last = TextPainter.truncated(cut.getLast(), metrics, maxWidth);
        cut.set(maxLines - 1, last.isEmpty() ? ellipsize(cut.getLast(), metrics, maxWidth) : last);
        return cut;
    }

    /** End index of the longest first line of {@code text}: after the last word that fits, else inside the first word. */
    private static int lineEnd(String text, FontMetrics metrics, int maxWidth) {
        int lastFit = -1;
        int i = 0;
        while (i < text.length()) {
            int space = text.indexOf(' ', i);
            int wordEnd = space < 0 ? text.length() : space;
            if (TextPainter.width(metrics, text.substring(0, wordEnd)) <= maxWidth) {
                lastFit = wordEnd;
            } else {
                break;
            }
            if (space < 0) {
                break;
            }
            i = space + 1;
        }
        if (lastFit > 0) {
            return lastFit;
        }
        // the first word alone is too wide: as many grapheme clusters as fit, at least one
        Matcher m = GRAPHEME.matcher(text);
        int end = 0;
        while (m.find()) {
            if (end > 0 && TextPainter.width(metrics, text.substring(0, m.end())) > maxWidth) {
                break;
            }
            end = m.end();
        }
        return end;
    }
}
