package dev.inkboard.messages.render;

import dev.inkboard.spi.render.Symbol;
import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.doc.Paragraph;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.Run;
import dev.inkboard.spi.render.Fonts;
import dev.inkboard.spi.render.Hyphenator;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.font.LineMetrics;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Draws a {@link RichDocument} into a rectangle with Java2D: mixed runs per line, word wrap (break
 * opportunities of {@link BreakIterator#getLineInstance(Locale)}), long words broken between
 * grapheme clusters, paragraph alignment, bullets, bold (bundled bold face), synthesized italic
 * (shear), drawn underline, vector symbols and a placeholder for glyphs the font lacks.
 *
 * <p><b>Shrink to fit:</b> all sizes are scaled together, starting at {@link Options#baseSize()}
 * for size M and going down in steps of {@value #STEP} until the text fits the rectangle. At
 * {@link Options#minBaseSize()} the text is laid out once more; the lines that fit are drawn and
 * the last one ends with "…". Nothing is ever drawn outside the rectangle.
 *
 * <p>Deterministic: the result depends only on the document, the rectangle, the options and the
 * fonts. Thread-safe (no state).
 */
public final class RichTextRenderer {

    /** Factor between two shrink steps. */
    public static final double STEP = 0.92;
    /** Synthesized italic: horizontal shear (about 11 degrees). */
    static final double ITALIC_SHEAR = -0.2;

    private static final String ELLIPSIS = "…";

    private RichTextRenderer() {
    }

    /** Vertical placement of the text block. */
    public enum VerticalAlign {
        TOP, CENTER
    }

    /**
     * @param baseSize     font size in pixels of size M before shrinking
     * @param minBaseSize  smallest size M; below it the text is cut with an ellipsis
     * @param alignOverride every paragraph gets this alignment, or {@code null} for the document's
     * @param vertical     placement of the text block
     * @param locale       for the line break rules
     */
    public record Options(float baseSize, float minBaseSize, Align alignOverride, VerticalAlign vertical,
            Locale locale) {

        public Options {
            if (!(baseSize > 0) || !(minBaseSize > 0)) {
                throw new IllegalArgumentException("sizes must be positive");
            }
            minBaseSize = Math.min(minBaseSize, baseSize);
            Objects.requireNonNull(vertical, "vertical");
            Objects.requireNonNull(locale, "locale");
        }
    }

    /**
     * What was drawn.
     *
     * @param baseSize  size M that was used
     * @param lines     number of lines drawn
     * @param truncated true if text was left out (ellipsis)
     * @param height    height of the drawn block in pixels
     * @param maxWidth  widest drawn line in pixels
     */
    public record Result(float baseSize, int lines, boolean truncated, int height, int maxWidth) {
    }

    /** Lays out and draws; the color of {@code g} is used for text and symbols. */
    public static Result render(Graphics2D g, Rectangle area, RichDocument document, Options options, Fonts fonts) {
        Layout layout = cachedFit(g, area, document, options, fonts);
        if (layout == null) {
            return new Result(options.minBaseSize(), 0, !trimmed(document).isEmpty(), 0, 0);
        }
        draw(g, area, layout, options);
        return new Result(layout.baseSize, layout.lines.size(), layout.truncated, layout.height(), layout.maxWidth());
    }

    /** Everything a layout depends on (the area's position does not matter, only its size). */
    private record LayoutKey(RichDocument document, int width, int height, Options options,
            java.awt.font.FontRenderContext frc, Fonts fonts) {
    }

    private static final int LAYOUT_CACHE_SIZE = 64;

    /**
     * Recent layouts: a Kindle fetching the same page again (or a page with several message
     * widgets) reuses the shrink-to-fit result instead of searching the size again. Layouts are not
     * changed by drawing, so they can be shared; bounded, least recently used out.
     */
    private static final java.util.Map<LayoutKey, java.util.Optional<Layout>> LAYOUTS =
            java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(16, 0.75f, true) {
                private static final long serialVersionUID = 1L;

                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<LayoutKey, java.util.Optional<Layout>> eldest) {
                    return size() > LAYOUT_CACHE_SIZE;
                }
            });

    static Layout cachedFit(Graphics2D g, Rectangle area, RichDocument document, Options options, Fonts fonts) {
        LayoutKey key = new LayoutKey(document, area.width, area.height, options, g.getFontRenderContext(), fonts);
        java.util.Optional<Layout> cached = LAYOUTS.get(key);
        if (cached == null) {
            // computed outside the lock: two renders of the same text may both compute it once
            cached = java.util.Optional.ofNullable(fit(g, area, document, options, fonts));
            LAYOUTS.put(key, cached);
        }
        return cached.orElse(null);
    }

    /** Number of cached layouts (tests). */
    static int cachedLayouts() {
        return LAYOUTS.size();
    }

    /** The layout that is drawn: the largest size that fits, or the cut layout at the minimum size. */
    static Layout fit(Graphics2D g, Rectangle area, RichDocument document, Options options, Fonts fonts) {
        List<Paragraph> paragraphs = trimmed(document);
        if (paragraphs.isEmpty() || area.width < 1 || area.height < 1) {
            return null;
        }
        FontCache cache = new FontCache(g, fonts);
        double scale = 1.0;
        double failed = -1;
        while (true) {
            float base = Math.max(options.minBaseSize(), (float) (options.baseSize() * scale));
            Layout layout = layout(paragraphs, area.width, base, options, cache);
            if (fits(layout, area)) {
                return failed < 0 ? layout : refine(paragraphs, area, options, cache, scale, failed, layout);
            }
            if (base <= options.minBaseSize()) {
                return cut(layout, area.width, area.height, cache);
            }
            failed = scale;
            scale *= STEP;
        }
    }

    private static boolean fits(Layout layout, Rectangle area) {
        return layout.height() <= area.height && layout.maxWidth() <= area.width;
    }

    /** Bisects between a fitting and a failing scale, so the text uses the space it has (deterministic). */
    private static Layout refine(List<Paragraph> paragraphs, Rectangle area, Options options, FontCache cache,
            double fitting, double failing, Layout best) {
        double low = fitting;
        double high = failing;
        Layout result = best;
        for (int i = 0; i < 5; i++) {
            double middle = (low + high) / 2;
            Layout layout = layout(paragraphs, area.width,
                    Math.max(options.minBaseSize(), (float) (options.baseSize() * middle)), options, cache);
            if (fits(layout, area)) {
                low = middle;
                result = layout;
            } else {
                high = middle;
            }
        }
        return result;
    }

    /** Leading and trailing empty paragraphs take no space. */
    private static List<Paragraph> trimmed(RichDocument document) {
        List<Paragraph> paragraphs = document.paragraphs();
        int start = 0;
        int end = paragraphs.size();
        while (start < end && paragraphs.get(start).text().isBlank()) {
            start++;
        }
        while (end > start && paragraphs.get(end - 1).text().isBlank()) {
            end--;
        }
        return paragraphs.subList(start, end);
    }

    // ---- layout -------------------------------------------------------------------------------

    /** Fonts and metrics of one layout pass, by style and pixel size. */
    private static final class FontCache {

        private final Graphics2D g;
        private final Fonts fonts;
        private final Map<String, FontMetrics> metrics = new HashMap<>();
        private final Map<String, Integer> widths = new HashMap<>();

        FontCache(Graphics2D g, Fonts fonts) {
            this.g = g;
            this.fonts = fonts;
        }

        FontMetrics metrics(boolean bold, int size) {
            return metrics.computeIfAbsent((bold ? "b" : "r") + size,
                    key -> g.getFontMetrics(bold ? fonts.bold(size) : fonts.regular(size)));
        }

        int width(FontMetrics fm, String text) {
            return widths.computeIfAbsent(fm.getFont().getFontName() + '\u0000' + fm.getFont().getSize() + '\u0000'
                    + text, key -> fm.stringWidth(text));
        }
    }

    /** One grapheme cluster (or forced line break) of a paragraph, measured at one size. */
    static final class Cell {
        final Run run;
        final Glyphs.Glyph glyph;
        final FontMetrics fm;
        final int size;
        final int width;
        final boolean space;
        final boolean newline;
        boolean breakAfter;

        Cell(Run run, Glyphs.Glyph glyph, FontMetrics fm, int size, int width, boolean space, boolean newline) {
            this.run = run;
            this.glyph = glyph;
            this.fm = fm;
            this.size = size;
            this.width = width;
            this.space = space;
            this.newline = newline;
        }

        private int[] ink;

        /**
         * Ink beyond the pen box: {@code {left, right, above the baseline, below the baseline}} in
         * pixels. Glyphs such as j have a negative left side bearing, synthesized italic slants
         * descenders to the left and tops to the right, stacked combining marks rise above the
         * font's ascent, and vector symbols have their own measured bounds.
         */
        int[] ink() {
            if (ink == null) {
                int[] result = {0, 0, 0, 0};
                if (glyph != null && !space && !newline) {
                    if (glyph.isText() && !glyph.text().isEmpty()) {
                        // TextLayout shapes like drawString (mark positioning), a plain glyph vector does not
                        java.awt.geom.Rectangle2D b = new java.awt.font.TextLayout(glyph.text(), fm.getFont(),
                                fm.getFontRenderContext()).getBounds();
                        if (!b.isEmpty()) {
                            double shear = run.italic() ? ITALIC_SHEAR : 0;
                            double left = b.getX() + shear * b.getMaxY();
                            double right = b.getMaxX() + shear * b.getY();
                            // one extra pixel for antialiasing when anything sticks out
                            result[0] = left < 0 ? (int) Math.ceil(-left) + 1 : 0;
                            result[1] = right > width ? (int) Math.ceil(right - width) + 1 : 0;
                            result[2] = (int) Math.ceil(-b.getY()) + 1;
                            result[3] = (int) Math.ceil(b.getMaxY()) + 1;
                        }
                    } else if (glyph.symbol() != null) {
                        int[] bounds = glyph.symbol().inkBounds(size, run.bold());
                        result[0] = Math.max(0, -bounds[0]);
                        result[1] = Math.max(0, bounds[2] - width);
                        result[2] = Math.max(0, -bounds[1]);
                        result[3] = Math.max(0, bounds[3]);
                    }
                }
                ink = result;
            }
            return ink;
        }

        /** Horizontal ink outside the advance: {@code {left, right}}. */
        int[] overhang() {
            return new int[] {ink()[0], ink()[1]};
        }
    }

    /** One line: its cells (trailing spaces included), its width without them, its metrics. */
    static final class Line {
        final List<Cell> cells = new ArrayList<>();
        final Paragraph paragraph;
        final boolean first;
        int ascent;
        int descent;
        int leading;
        /** Space before this line (paragraph spacing). */
        int gapBefore;
        int indent;
        boolean ellipsis;
        Cell ellipsisCell;

        Line(Paragraph paragraph, boolean first) {
            this.paragraph = paragraph;
            this.first = first;
        }

        /** Width of the drawn line: visible cells, ellipsis, and the overhang of synthesized italic. */
        int width() {
            int end = visibleEnd();
            int width = 0;
            for (int i = 0; i < end; i++) {
                width += cells.get(i).width;
            }
            if (ellipsis && ellipsisCell != null) {
                width += ellipsisCell.width;
            }
            return width == 0 ? 0 : leftPad() + width + rightPad();
        }

        private int visibleEnd() {
            int end = cells.size();
            while (end > 0 && (cells.get(end - 1).space || cells.get(end - 1).newline)) {
                end--;
            }
            return end;
        }

        /**
         * Ink left of the pen position of the line: the largest left overhang of any drawn cell minus the advance
         * before it (negative bearing, italic descenders; usually the first cell, but a narrow first cell can be
         * outreached by a wide overhang behind it).
         */
        int leftPad() {
            return extent()[0];
        }

        /**
         * Ink right of the line's total advance: the largest right overhang of any drawn cell beyond the end (italic
         * tops, stacked combining marks; not only the last cell, whose ink an earlier, wider overhang can pass when
         * a narrow cell such as "j" follows it).
         */
        int rightPad() {
            return extent()[1];
        }

        /** {@code {left, right}} ink outside the advance of the drawn cells (visible cells plus the ellipsis). */
        private int[] extent() {
            List<Cell> drawn = new ArrayList<>(cells.subList(0, visibleEnd()));
            if (ellipsis && ellipsisCell != null) {
                drawn.add(ellipsisCell);
            }
            if (drawn.isEmpty() || visibleEnd() == 0 && !(ellipsis && ellipsisCell != null)) {
                return new int[] {0, 0};
            }
            int advance = 0;
            int left = 0;
            int right = 0;
            for (Cell cell : drawn) {
                int[] overhang = cell.overhang();
                left = Math.max(left, overhang[0] - advance);
                right = Math.max(right, advance + cell.width + overhang[1]);
                advance += cell.width;
            }
            return new int[] {left, Math.max(0, right - advance)};
        }

        int height() {
            return ascent + descent + leading;
        }

        void measure(FontMetrics fallback) {
            ascent = 0;
            descent = 0;
            leading = 0;
            for (Cell cell : cells) {
                // the font's line box, grown where the ink needs more (stacked marks, symbols)
                ascent = Math.max(ascent, Math.max(cell.fm.getAscent(), cell.ink()[2]));
                descent = Math.max(descent, Math.max(cell.fm.getDescent(), cell.ink()[3]));
                leading = Math.max(leading, cell.fm.getLeading());
            }
            if (ascent == 0 && descent == 0) {
                ascent = fallback.getAscent();
                descent = fallback.getDescent();
                leading = fallback.getLeading();
            }
        }
    }

    /** All lines of the text at one base size. */
    static final class Layout {
        final List<Line> lines = new ArrayList<>();
        final float baseSize;
        boolean truncated;

        Layout(float baseSize) {
            this.baseSize = baseSize;
        }

        int height() {
            int height = 0;
            for (Line line : lines) {
                height += line.gapBefore + line.height();
            }
            return height;
        }

        int maxWidth() {
            int width = 0;
            for (Line line : lines) {
                width = Math.max(width, line.indent + line.width());
            }
            return width;
        }
    }

    static int fontSize(float base, Run run) {
        return Math.max(1, Math.round(base * (float) run.size().factor()));
    }

    private static Layout layout(List<Paragraph> paragraphs, int width, float base, Options options, FontCache cache) {
        Layout layout = new Layout(base);
        FontMetrics normal = cache.metrics(false, Math.max(1, Math.round(base)));
        int paragraphGap = Math.round(normal.getHeight() * 0.35f);
        int bulletGap = Math.round(normal.getHeight() * 0.12f);
        Paragraph previous = null;
        for (Paragraph paragraph : paragraphs) {
            List<Cell> cells = cells(paragraph, base, options.locale(), cache);
            int bulletSize = paragraph.runs().isEmpty() ? Math.round(base) : fontSize(base, paragraph.runs().getFirst());
            int indent = paragraph.bullet() ? Math.round(bulletSize * 1.0f) : 0;
            int available = Math.max(1, width - indent);
            List<Line> lines = wrap(paragraph, cells, available, normal,
                    Hyphenator.forLocale(options.locale()), cache);
            for (int i = 0; i < lines.size(); i++) {
                Line line = lines.get(i);
                line.indent = indent;
                if (i == 0 && previous != null) {
                    line.gapBefore = previous.bullet() && paragraph.bullet() ? bulletGap : paragraphGap;
                }
                layout.lines.add(line);
            }
            previous = paragraph;
        }
        return layout;
    }

    /** The cells of a paragraph with their break opportunities. */
    private static List<Cell> cells(Paragraph paragraph, float base, Locale locale, FontCache cache) {
        List<Cell> cells = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        List<Integer> ends = new ArrayList<>();
        for (Run run : paragraph.runs()) {
            int size = fontSize(base, run);
            FontMetrics fm = cache.metrics(run.bold(), size);
            for (String cluster : Glyphs.clusters(run.text())) {
                text.append(cluster);
                ends.add(text.length());
                if (cluster.equals("\n")) {
                    cells.add(new Cell(run, null, fm, size, 0, false, true));
                    continue;
                }
                Glyphs.Glyph glyph = Glyphs.classify(cluster, fm.getFont());
                boolean space = glyph.isText() && !glyph.text().isEmpty() && glyph.text().isBlank();
                int width = glyph.isEmpty() ? 0
                        : glyph.isText() ? cache.width(fm, glyph.text()) : glyph.symbol().advance(size);
                cells.add(new Cell(run, glyph, fm, size, width, space, false));
            }
        }
        BreakIterator breaks = BreakIterator.getLineInstance(locale);
        breaks.setText(text.toString());
        int cell = 0;
        for (int position = breaks.next(); position != BreakIterator.DONE; position = breaks.next()) {
            while (cell < ends.size() && ends.get(cell) < position) {
                cell++;
            }
            if (cell < ends.size() && ends.get(cell) == position) {
                cells.get(cell).breakAfter = true;
            }
        }
        return cells;
    }

    /**
     * Greedy line filling. A word that is wider than a line is hyphenated at the last pattern point that fits
     * ({@link Hyphenator}, the target's language; words of at most {@link Hyphenator#MAX_WORD_LENGTH} clusters), and
     * only without one broken between clusters.
     *
     * <p>Linear-ish in the paragraph: the word ends and the cumulative advances of the visible cells are computed once
     * per paragraph; the sum of advances is a lower bound of a line's drawn width (ink overhangs only add), so a word
     * that cannot fit is rejected without building and measuring the line, and the longest piece of a long word is
     * found by binary search on the cumulative advances plus a few exact checks. (Measuring a probe line for every
     * pattern point of the whole rest of the word, for every line, made a 2000-letter word cubic: 5-10 s.)
     */
    private static List<Line> wrap(Paragraph paragraph, List<Cell> cells, int width, FontMetrics fallback,
            Hyphenator hyphenator, FontCache cache) {
        int n = cells.size();
        // advance[k]: sum of the widths of the solid (not space, not newline) cells 0..k-1
        long[] advance = new long[n + 1];
        // wordEnd[k]: last cell of the word that starts at k (up to and including the next break or forced break)
        int[] wordEnd = new int[n];
        for (int k = 0; k < n; k++) {
            Cell cell = cells.get(k);
            advance[k + 1] = advance[k] + (cell.space || cell.newline ? 0 : cell.width);
        }
        for (int k = n - 1; k >= 0; k--) {
            boolean stop = k == n - 1 || cells.get(k).breakAfter || cells.get(k).newline || cells.get(k + 1).newline;
            wordEnd[k] = stop ? k : wordEnd[k + 1];
        }
        List<Line> lines = new ArrayList<>();
        Line line = new Line(paragraph, true);
        long lineAdvance = 0; // solid advance of the cells on the line
        int i = 0;
        boolean softWrapped = false;
        while (i < n) {
            int end = wordEnd[i];
            if (cells.get(i).newline) {
                line.cells.add(cells.get(i));
                finish(line, fallback, lines);
                line = new Line(paragraph, false);
                lineAdvance = 0;
                softWrapped = false;
                i++;
                continue;
            }
            // a wrapped line does not start with spaces
            if (softWrapped && line.cells.isEmpty()) {
                while (i <= end && cells.get(i).space) {
                    i++;
                }
                if (i > end) {
                    continue;
                }
            }
            long wordAdvance = advance[end + 1] - advance[i];
            if (lineAdvance + wordAdvance <= width) {
                int before = line.cells.size();
                line.cells.addAll(cells.subList(i, end + 1));
                if (line.width() <= width) {
                    lineAdvance += wordAdvance;
                    i = end + 1;
                    continue;
                }
                while (line.cells.size() > before) {
                    line.cells.removeLast();
                }
            }
            if (!line.cells.isEmpty()) {
                finish(line, fallback, lines);
                line = new Line(paragraph, false);
                lineAdvance = 0;
                softWrapped = true;
                continue;
            }
            // the word alone does not fit: hyphenated where the patterns allow it ...
            int split = end - i + 1 <= Hyphenator.MAX_WORD_LENGTH
                    ? hyphenSplit(paragraph, cells, advance, i, end, width, hyphenator, cache)
                    : -1;
            if (split > i) {
                line.cells.addAll(cells.subList(i, split));
                line.cells.add(hyphen(cells.get(split - 1), cache));
                i = split;
                finish(line, fallback, lines);
                line = new Line(paragraph, false);
                lineAdvance = 0;
                softWrapped = true;
                continue;
            }
            // ... else as many clusters as fit, at least one
            int last = lastFitting(advance, i, end, width); // upper bound by the advances
            while (last > i && probeWidth(paragraph, cells, i, last + 1, null) > width) {
                last--;
            }
            line.cells.addAll(cells.subList(i, last + 1));
            i = last + 1;
            finish(line, fallback, lines);
            line = new Line(paragraph, false);
            lineAdvance = 0;
            softWrapped = true;
        }
        if (!line.cells.isEmpty() || lines.isEmpty() || (!lines.isEmpty() && lastIsNewline(lines))) {
            finish(line, fallback, lines);
        }
        return lines;
    }

    /**
     * The largest {@code k} in {@code from..to} whose cells {@code from..k} have at most {@code width} solid advance
     * (binary search on the cumulative advances); {@code from} if not even that cell fits (a line takes at least one).
     */
    private static int lastFitting(long[] advance, int from, int to, long width) {
        int low = from; // answer candidate
        int high = to;
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (advance[middle + 1] - advance[from] <= width) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low;
    }

    /** Drawn width of a line of {@code cells[from..to-1]}, plus {@code hyphen} if not null. */
    private static int probeWidth(Paragraph paragraph, List<Cell> cells, int from, int to, Cell hyphen) {
        Line probe = new Line(paragraph, false);
        probe.cells.addAll(cells.subList(from, to));
        if (hyphen != null) {
            probe.cells.add(hyphen);
        }
        return probe.width();
    }

    /**
     * The cell index {@code k} (in {@code from < k <= to}) at which the word {@code cells[from..to]} is broken
     * with an added hyphen so that {@code cells[from..k-1]} plus the hyphen fit {@code width}: the last such
     * pattern point, {@code -1} for none. Symbols and other non-text clusters are never broken here. Points whose
     * advance alone (a lower bound of the drawn width) is too wide are skipped without a probe line.
     */
    private static int hyphenSplit(Paragraph paragraph, List<Cell> cells, long[] advance, int from, int to,
            int width, Hyphenator hyphenator, FontCache cache) {
        StringBuilder word = new StringBuilder();
        Map<Integer, Integer> cellAt = new HashMap<>();
        for (int k = from; k <= to; k++) {
            cellAt.put(word.length(), k);
            Cell cell = cells.get(k);
            word.append(cell.glyph != null && cell.glyph.isText() ? cell.glyph.text() : "￼");
        }
        int[] points = hyphenator.points(word.toString());
        for (int p = points.length - 1; p >= 0; p--) {
            Integer k = cellAt.get(points[p]);
            if (k == null || k <= from) {
                continue;
            }
            Cell hyphen = hyphen(cells.get(k - 1), cache);
            if (advance[k] - advance[from] + hyphen.width > width) {
                continue;
            }
            if (probeWidth(paragraph, cells, from, k, hyphen) <= width) {
                return k;
            }
        }
        return -1;
    }

    /** A hyphen in the style of {@code before}, the last cell before a hyphenation point. */
    private static Cell hyphen(Cell before, FontCache cache) {
        Glyphs.Glyph glyph = Glyphs.classify("-", before.fm.getFont());
        return new Cell(before.run, glyph, before.fm, before.size, cache.width(before.fm, "-"), false, false);
    }

    private static boolean lastIsNewline(List<Line> lines) {
        Line last = lines.getLast();
        return !last.cells.isEmpty() && last.cells.getLast().newline;
    }

    private static void finish(Line line, FontMetrics fallback, List<Line> lines) {
        line.measure(fallback);
        lines.add(line);
    }

    /** Keeps the lines that fit the height; the last kept line gets an ellipsis. */
    private static Layout cut(Layout full, int width, int height, FontCache cache) {
        Layout cut = new Layout(full.baseSize);
        cut.truncated = true;
        int used = 0;
        for (Line line : full.lines) {
            int needed = (cut.lines.isEmpty() ? 0 : line.gapBefore) + line.height();
            // a line that is too high, or a single cluster wider than the area (tiny widget): stop before it
            if (used + needed > height || line.indent + line.width() > width) {
                break;
            }
            if (cut.lines.isEmpty()) {
                line.gapBefore = 0;
            }
            cut.lines.add(line);
            used += needed;
        }
        if (cut.lines.isEmpty() && !full.lines.isEmpty() && full.lines.getFirst().height() <= height) {
            // not even the first cluster fits the width (tiny widget): show that text is missing,
            // an ellipsis alone, rather than nothing
            Line first = full.lines.getFirst();
            first.gapBefore = 0;
            cut.lines.add(first);
        }
        if (cut.lines.isEmpty()) {
            return null;
        }
        Line last = cut.lines.getLast();
        Run run = last.cells.isEmpty() ? null : last.cells.getLast().run;
        if (run == null) {
            run = last.paragraph.runs().isEmpty() ? Run.plain(ELLIPSIS) : last.paragraph.runs().getLast();
        }
        int size = fontSize(full.baseSize, run);
        FontMetrics fm = cache.metrics(run.bold(), size);
        Cell ellipsis = new Cell(run, new Glyphs.Glyph(ELLIPSIS, ELLIPSIS, null), fm, size,
                cache.width(fm, ELLIPSIS), false, false);
        // remove clusters from the end until the line and the ellipsis fit
        last.ellipsis = true;
        last.ellipsisCell = ellipsis;
        trimBeforeEllipsis(last);
        while (!last.cells.isEmpty() && last.width() > width - last.indent) {
            last.cells.removeLast();
            trimBeforeEllipsis(last);
        }
        if (last.width() > width - last.indent) {
            last.ellipsisCell = null;
        }
        if (cut.lines.size() == 1 && last.cells.isEmpty() && (last.ellipsisCell == null || last.indent > width)) {
            return null; // not even an ellipsis fits
        }
        return cut;
    }

    /** Punctuation that looks wrong right before the "…" ("vergessen.…"); closing brackets and quotes stay. */
    private static final String TRIM_BEFORE_ELLIPSIS = ".,;:!?-‐‑–—/·…";

    /** Drops trailing spaces, line breaks and punctuation of a line that gets the ellipsis. */
    private static void trimBeforeEllipsis(Line line) {
        while (!line.cells.isEmpty()) {
            Cell cell = line.cells.getLast();
            boolean punctuation = cell.glyph != null && cell.glyph.isText() && cell.glyph.text().length() == 1
                    && TRIM_BEFORE_ELLIPSIS.indexOf(cell.glyph.text().charAt(0)) >= 0;
            if (cell.space || cell.newline || punctuation) {
                line.cells.removeLast();
            } else {
                break;
            }
        }
    }

    // ---- drawing ------------------------------------------------------------------------------

    private static void draw(Graphics2D g, Rectangle area, Layout layout, Options options) {
        int total = layout.height();
        int y = options.vertical() == VerticalAlign.CENTER ? area.y + Math.max(0, (area.height - total) / 2) : area.y;
        for (Line line : layout.lines) {
            y += line.gapBefore;
            int baseline = y + line.ascent;
            Align align = options.alignOverride() != null ? options.alignOverride() : line.paragraph.align();
            int textLeft = area.x + line.indent;
            int textWidth = area.width - line.indent;
            int lineWidth = line.width();
            int x = switch (align) {
                case LEFT -> textLeft;
                case CENTER -> textLeft + Math.max(0, (textWidth - lineWidth) / 2);
                case RIGHT -> textLeft + Math.max(0, textWidth - lineWidth);
            };
            if (line.first && line.paragraph.bullet()) {
                drawBullet(g, x - line.indent, baseline, line);
            }
            drawCells(g, line, x + line.leftPad(), baseline);
            y += line.height();
        }
    }

    private static void drawBullet(Graphics2D g, int left, int baseline, Line line) {
        int size = line.cells.isEmpty() ? line.ascent : line.cells.getFirst().size;
        float diameter = Math.max(3f, size * 0.3f);
        float cx = left + line.indent * 0.4f;
        float cy = baseline - size * 0.34f;
        g.fill(new Ellipse2D.Float(cx - diameter / 2f, cy - diameter / 2f, diameter, diameter));
    }

    private static void drawCells(Graphics2D g, Line line, int x, int baseline) {
        List<Cell> cells = new ArrayList<>(line.cells);
        int visibleEnd = cells.size();
        while (visibleEnd > 0 && (cells.get(visibleEnd - 1).space || cells.get(visibleEnd - 1).newline)) {
            visibleEnd--;
        }
        cells = new ArrayList<>(cells.subList(0, visibleEnd));
        if (line.ellipsis && line.ellipsisCell != null) {
            cells.add(line.ellipsisCell);
        }
        int cursor = x;
        int i = 0;
        while (i < cells.size()) {
            Cell first = cells.get(i);
            if (first.glyph == null || first.glyph.isEmpty()) {
                i++;
                continue;
            }
            if (!first.glyph.isText()) {
                first.glyph.symbol().paint(g, cursor, baseline, first.size, first.run.bold());
                underline(g, first, cursor, first.width, baseline);
                cursor += first.width;
                i++;
                continue;
            }
            // a group of text clusters with the same style: each cluster at the position the layout
            // measured (one drawString per group would use fractional advances and drift past the
            // measured width, so ink could leave the area); one continuous underline for the group
            int width = 0;
            int j = i;
            while (j < cells.size() && cells.get(j).glyph != null && cells.get(j).glyph.isText()
                    && cells.get(j).run.sameStyle(first.run) && cells.get(j).fm == first.fm) {
                Cell cell = cells.get(j);
                if (!cell.space) {
                    drawText(g, cell.glyph.text(), cell, cursor + width, baseline);
                }
                width += cell.width;
                j++;
            }
            underline(g, first, cursor, width, baseline);
            cursor += width;
            i = j;
        }
    }

    private static void drawText(Graphics2D g, String text, Cell style, int x, int baseline) {
        Font font = style.fm.getFont();
        g.setFont(font);
        if (style.run.italic()) {
            AffineTransform saved = g.getTransform();
            g.translate(x, baseline);
            g.shear(ITALIC_SHEAR, 0);
            g.drawString(text, 0, 0);
            g.setTransform(saved);
        } else {
            g.drawString(text, x, baseline);
        }
    }

    private static void underline(Graphics2D g, Cell style, int x, int width, int baseline) {
        if (!style.run.underline() || width <= 0) {
            return;
        }
        LineMetrics metrics = style.fm.getFont().getLineMetrics("x", g.getFontRenderContext());
        int thickness = Math.max(1, Math.round(Math.max(metrics.getUnderlineThickness(), style.size * 0.06f)));
        int offset = Math.max(1, Math.round(Math.max(metrics.getUnderlineOffset(), style.size * 0.08f)));
        g.fillRect(x, baseline + offset, width, thickness);
    }
}
