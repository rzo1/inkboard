package dev.inkboard.wifi.widget;

import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The text next to (or below) the QR code: a caption, labelled values (network name, password) and notes, laid out
 * for one width at one size step. A value is never shortened: it is broken at any character into at most
 * {@value #MAX_VALUE_LINES} lines, and an entry that needs more does not fit at that size (the widget then tries a
 * smaller size or leaves the entry out), so a password is either shown completely or not at all.
 *
 * <p>A <em>literal</em> value (the password, which a guest may have to type) is drawn so that it can be copied
 * exactly: every space is drawn as a visible open box (the font has no U+2423 glyph, so it is drawn with Java2D), a
 * line break never falls next to a space when another position is possible, and a broken line ends in a drawn
 * "continues" arrow. Passwords are printable ASCII, so neither mark can be mistaken for a character.
 */
final class QrTextBlock {

    static final int MAX_VALUE_LINES = 2;
    static final int MAX_TEXT_LINES = 2;

    /** Sizes at size step 1.0, in pixels of the reference device (1072 px wide). */
    private static final double TITLE = 40;
    private static final double LABEL = 22;
    private static final double VALUE = 32;
    private static final double NOTE = 22;
    private static final double SPACING = 10;
    private static final double MIN_SIZE = 14;

    private static final Pattern GRAPHEME = Pattern.compile("\\X");

    /** What kind of text an entry is. */
    enum Kind {
        /** Bold caption, wrapped onto at most two lines, the rest ellipsized. */
        TITLE,
        /** Small gray label and a bold value that is never shortened. */
        FIELD,
        /** Small gray text, wrapped onto at most two lines, the rest ellipsized. */
        NOTE
    }

    /**
     * One part of the text.
     *
     * @param priority the entry with the lowest priority is left out first when the text does not fit
     */
    record Entry(Kind kind, String label, String text, int priority, boolean literal) {

        static Entry title(String text, int priority) {
            return new Entry(Kind.TITLE, null, text, priority, false);
        }

        static Entry field(String label, String value, int priority) {
            return new Entry(Kind.FIELD, label, value, priority, false);
        }

        /** A field whose value must be copied character by character (visible spaces, marked line breaks). */
        static Entry literal(String label, String value, int priority) {
            return new Entry(Kind.FIELD, label, value, priority, true);
        }

        static Entry note(String text, int priority) {
            return new Entry(Kind.NOTE, null, text, priority, false);
        }

        /** Never shows the text: it may be a password. */
        @Override
        public String toString() {
            return "Entry[" + kind + ", priority=" + priority + "]";
        }
    }

    /**
     * One drawn line.
     *
     * @param literal   draw spaces visibly ({@link #spaceSlot}), see the class comment
     * @param continues the value goes on in the next line: draw the "continues" arrow after the text
     * @param markColor color of the space boxes and the arrow
     */
    private record Row(String text, Font font, Color color, int spaceBefore, boolean literal, boolean continues,
            Color markColor) {

        Row(String text, Font font, Color color, int spaceBefore) {
            this(text, font, color, spaceBefore, false, false, color);
        }

        int width(FontMetrics metrics) {
            return literal ? literalWidth(metrics, text) + (continues ? markerWidth(metrics) : 0)
                    : TextPainter.width(metrics, text);
        }
    }

    /** One line of a literal value. */
    record LiteralLine(String text, boolean continues) {
    }

    private final List<Row> rows;
    private final int width;
    private final int height;

    private QrTextBlock(List<Row> rows, int width, int height) {
        this.rows = List.copyOf(rows);
        this.width = width;
        this.height = height;
    }

    /** Width of the widest line in pixels. */
    int width() {
        return width;
    }

    /** Height of all lines and spaces in pixels. */
    int height() {
        return height;
    }

    /**
     * Lays the entries out at {@code factor} (1.0 = full size) for {@code maxWidth} pixels.
     *
     * @return {@code null} if an entry does not fit completely at this size and width
     */
    static QrTextBlock layout(Graphics2D g, RenderContext ctx, List<Entry> entries, double factor, int maxWidth) {
        return layout(g, ctx, entries, factor, maxWidth, MAX_VALUE_LINES);
    }

    /** As {@link #layout(Graphics2D, RenderContext, List, double, int)}, values on at most {@code valueLines}. */
    static QrTextBlock layout(Graphics2D g, RenderContext ctx, List<Entry> entries, double factor, int maxWidth,
            int valueLines) {
        if (maxWidth <= 0) {
            return null;
        }
        List<Row> rows = new ArrayList<>();
        int spacing = (int) Math.round(ctx.px(SPACING) * factor);
        int width = 0;
        int height = 0;
        for (Entry entry : entries) {
            int space = rows.isEmpty() ? 0 : spacing;
            List<Row> added = switch (entry.kind()) {
                case TITLE -> wrapped(g, entry.text(), ctx.fonts().bold(size(ctx, TITLE, factor)),
                        ctx.palette().black(), maxWidth, space, ctx.locale());
                case NOTE -> wrapped(g, entry.text(), ctx.fonts().regular(size(ctx, NOTE, factor)),
                        ctx.palette().dark(), maxWidth, space, ctx.locale());
                case FIELD -> field(g, entry, ctx, factor, maxWidth, space, valueLines);
            };
            if (added == null) {
                return null;
            }
            for (Row row : added) {
                FontMetrics metrics = g.getFontMetrics(row.font());
                width = Math.max(width, row.width(metrics));
                height += row.spaceBefore() + metrics.getHeight();
            }
            rows.addAll(added);
        }
        return new QrTextBlock(rows, width, height);
    }

    private static float size(RenderContext ctx, double reference, double factor) {
        return (float) Math.max(ctx.px(MIN_SIZE), Math.round(ctx.px(reference) * factor));
    }

    /** Word-wrapped text (hyphenated in the target's language), at most two lines, the last one ellipsized. */
    private static List<Row> wrapped(Graphics2D g, String text, Font font, Color color, int maxWidth, int space,
            java.util.Locale locale) {
        String shown = TextPainter.displayable(text, font);
        FontMetrics metrics = g.getFontMetrics(font);
        List<String> lines = TextPainter.wrap(shown, metrics, maxWidth, locale);
        if (lines.isEmpty()) {
            return List.of();
        }
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < Math.min(MAX_TEXT_LINES, lines.size()); i++) {
            boolean lastShown = i == MAX_TEXT_LINES - 1 && lines.size() > MAX_TEXT_LINES;
            String line = lastShown ? TextPainter.truncated(lines.get(i), metrics, maxWidth)
                    : TextPainter.ellipsize(lines.get(i), metrics, maxWidth);
            if (line.isEmpty()) {
                return null;
            }
            rows.add(new Row(line, font, color, i == 0 ? space : 0));
        }
        return rows;
    }

    /** Label line plus the value broken at any character; {@code null} if the value needs too many lines. */
    private static List<Row> field(Graphics2D g, Entry entry, RenderContext ctx, double factor, int maxWidth,
            int space, int valueLines) {
        Font labelFont = ctx.fonts().regular(size(ctx, LABEL, factor));
        Font valueFont = ctx.fonts().bold(size(ctx, VALUE, factor));
        FontMetrics labelMetrics = g.getFontMetrics(labelFont);
        String label = TextPainter.ellipsize(entry.label(), labelMetrics, maxWidth);
        if (label.isEmpty()) {
            return null;
        }
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(label, labelFont, ctx.palette().dark(), space));
        if (entry.literal()) {
            List<LiteralLine> value = breakLiteral(entry.text(), g.getFontMetrics(valueFont), maxWidth);
            if (value == null || value.size() > valueLines) {
                return null;
            }
            for (LiteralLine line : value) {
                rows.add(new Row(line.text(), valueFont, ctx.palette().black(), 0, true, line.continues(),
                        ctx.palette().dark()));
            }
            return rows;
        }
        List<String> value = breakAnywhere(TextPainter.displayable(entry.text(), valueFont),
                g.getFontMetrics(valueFont), maxWidth);
        if (value == null || value.size() > valueLines) {
            return null;
        }
        for (String line : value) {
            rows.add(new Row(line, valueFont, ctx.palette().black(), 0));
        }
        return rows;
    }

    /** Width of the box that stands for one space of a literal value: at least the width of an "n". */
    static int spaceSlot(FontMetrics metrics) {
        return Math.max(metrics.charWidth(' '), metrics.charWidth('n'));
    }

    /** Width of the "continues" arrow including the gap before it. */
    static int markerWidth(FontMetrics metrics) {
        return Math.max(4, metrics.charWidth('n')) + Math.max(2, metrics.charWidth(' ') / 2);
    }

    /** Width of a literal line: text runs at their font width, every space as {@link #spaceSlot}. */
    static int literalWidth(FontMetrics metrics, String text) {
        int width = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == ' ') {
                width += TextPainter.width(metrics, text.substring(start, i)) + spaceSlot(metrics);
                start = i + 1;
            }
        }
        return width + TextPainter.width(metrics, text.substring(start));
    }

    /**
     * Breaks a literal value into lines of whole grapheme clusters. Every line but the last reserves room for the
     * "continues" arrow, and a break is moved away from a space (no line ends or starts with one) whenever the line
     * keeps at least one character. {@code null} if a single character plus the arrow is wider than the line.
     */
    static List<LiteralLine> breakLiteral(String text, FontMetrics metrics, int maxWidth) {
        List<String> clusters = new ArrayList<>();
        Matcher matcher = GRAPHEME.matcher(text);
        while (matcher.find()) {
            clusters.add(matcher.group());
        }
        List<LiteralLine> lines = new ArrayList<>();
        int marker = markerWidth(metrics);
        int start = 0;
        while (start < clusters.size()) {
            String rest = String.join("", clusters.subList(start, clusters.size()));
            if (literalWidth(metrics, rest) <= maxWidth) {
                lines.add(new LiteralLine(rest, false));
                break;
            }
            int end = start;
            while (end < clusters.size()
                    && literalWidth(metrics, String.join("", clusters.subList(start, end + 1))) + marker <= maxWidth) {
                end++;
            }
            if (end == start) {
                return null;
            }
            int preferred = end;
            while (preferred - 1 > start && (clusters.get(preferred - 1).equals(" ")
                    || preferred < clusters.size() && clusters.get(preferred).equals(" "))) {
                preferred--;
            }
            if (!clusters.get(preferred - 1).equals(" ")
                    && (preferred >= clusters.size() || !clusters.get(preferred).equals(" "))) {
                end = preferred;
            }
            lines.add(new LiteralLine(String.join("", clusters.subList(start, end)), true));
            start = end;
        }
        return lines;
    }

    /**
     * Breaks a value into lines of whole grapheme clusters at any position; {@code null} if a single cluster is
     * wider than the line.
     */
    static List<String> breakAnywhere(String text, FontMetrics metrics, int maxWidth) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        Matcher clusters = GRAPHEME.matcher(text);
        while (clusters.find()) {
            String cluster = clusters.group();
            if (TextPainter.width(metrics, line + cluster) <= maxWidth) {
                line.append(cluster);
                continue;
            }
            if (line.isEmpty()) {
                return null;
            }
            lines.add(line.toString());
            line.setLength(0);
            if (TextPainter.width(metrics, cluster) > maxWidth) {
                return null;
            }
            line.append(cluster);
        }
        if (!line.isEmpty()) {
            lines.add(line.toString());
        }
        return lines;
    }

    /** Draws the block top-down from {@code y}, each line aligned in {@code (x, width)}. */
    void paint(Graphics2D g, int x, int y, int areaWidth, TextPainter.Align align) {
        Graphics2D t = (Graphics2D) g.create();
        try {
            TextPainter.applyHints(t);
            int top = y;
            for (Row row : rows) {
                t.setFont(row.font());
                t.setColor(row.color());
                FontMetrics metrics = t.getFontMetrics();
                top += row.spaceBefore();
                if (row.literal()) {
                    paintLiteral(t, row, metrics, x, top + metrics.getAscent(), areaWidth, align);
                } else {
                    TextPainter.drawLine(t, row.text(), x, top + metrics.getAscent(), areaWidth, align);
                }
                top += metrics.getHeight();
            }
        } finally {
            t.dispose();
        }
    }

    /** A literal line: text runs, a drawn open box per space, and the "continues" arrow if the value goes on. */
    private static void paintLiteral(Graphics2D g, Row row, FontMetrics metrics, int x, int baseline, int areaWidth,
            TextPainter.Align align) {
        int rowWidth = row.width(metrics);
        int left = switch (align) {
            case LEFT -> x;
            case CENTER -> x + (areaWidth - rowWidth) / 2;
            case RIGHT -> x + areaWidth - rowWidth;
        };
        int stroke = Math.max(1, Math.round(row.font().getSize2D() / 14f));
        String text = row.text();
        int start = 0;
        for (int i = 0; i <= text.length(); i++) {
            if (i < text.length() && text.charAt(i) != ' ') {
                continue;
            }
            String run = text.substring(start, i);
            g.setColor(row.color());
            TextPainter.drawString(g, run, left, baseline);
            left += TextPainter.width(metrics, run);
            if (i < text.length()) {
                int slot = spaceSlot(metrics);
                int pad = Math.max(1, slot / 6);
                int tick = Math.max(stroke + 1, Math.round(metrics.getAscent() * 0.28f));
                g.setColor(row.markColor());
                g.fillRect(left + pad, baseline - stroke, slot - 2 * pad, stroke);
                g.fillRect(left + pad, baseline - tick, stroke, tick);
                g.fillRect(left + slot - pad - stroke, baseline - tick, stroke, tick);
                left += slot;
            }
            start = i + 1;
        }
        if (row.continues()) {
            int gap = Math.max(2, metrics.charWidth(' ') / 2);
            int width = markerWidth(metrics) - gap;
            int x0 = left + gap;
            int y = baseline - Math.round(metrics.getAscent() * 0.25f);
            int top = baseline - Math.round(metrics.getAscent() * 0.7f);
            int head = Math.max(2, width / 3);
            g.setColor(row.markColor());
            g.fillRect(x0 + width - stroke, top, stroke, y - top + stroke);
            g.fillRect(x0 + head, y, width - head, stroke);
            g.fillPolygon(new int[] {x0, x0 + head, x0 + head}, new int[] {y + stroke / 2, y - head + stroke / 2,
                    y + head + stroke / 2}, 3);
        }
    }
}
