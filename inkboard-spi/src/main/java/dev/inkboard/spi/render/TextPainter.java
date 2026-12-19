package dev.inkboard.spi.render;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Text helpers shared by all widgets: rendering hints, wrapping, shortening, aligned drawing. */
public final class TextPainter {

    /** Horizontal alignment inside an area. */
    public enum Align {
        LEFT, CENTER, RIGHT
    }

    private static final String ELLIPSIS = "…";
    private static final Pattern GRAPHEME = Pattern.compile("\\X");

    private TextPainter() {
    }

    /**
     * The rendering hints of all Inkboard output: anti-aliased shapes and text (gray levels, no
     * LCD sub-pixels), integer glyph positions. The core sets them before a widget is called.
     */
    public static void applyHints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_NORMALIZE);
    }

    /**
     * The largest size of {@code base} between {@code minSize} and {@code maxSize} (pixels, in steps
     * of one) at which {@code text} is at most {@code maxWidth} wide; {@code minSize} if none fits.
     */
    public static Font fit(Graphics2D g, Font base, String text, int maxWidth, float maxSize, float minSize) {
        float size = Math.max(minSize, (float) Math.floor(maxSize));
        Font font = base.deriveFont(size);
        while (size > minSize && width(g.getFontMetrics(font), text) > maxWidth) {
            size = Math.max(minSize, size - 1f);
            font = base.deriveFont(size);
        }
        return font;
    }

    /**
     * Shortens a text with an ellipsis so that it is at most {@code maxWidth} pixels wide: its longest prefix of
     * whole grapheme clusters plus "…" (an accent stays on its letter, a ZWJ emoji sequence or a flag stays
     * whole; trailing spaces and punctuation before the "…" are dropped, see {@link #withEllipsis}); {@code ""} if
     * not even one cluster plus "…" fits. A text that fits is returned unchanged.
     */
    public static String ellipsize(String text, FontMetrics metrics, int maxWidth) {
        if (width(metrics, text) <= maxWidth) {
            return text;
        }
        return truncated(text, metrics, maxWidth);
    }

    /**
     * The text marked as cut, even if it would fit: the longest prefix of whole grapheme clusters (the whole text
     * first) that fits {@code maxWidth} together with "…" ({@link #withEllipsis}); {@code ""} if not even one cluster
     * plus "…" fits. For the last visible line of a text that goes on ("vergessen.", more lines hidden → "vergessen…").
     */
    public static String truncated(String text, FontMetrics metrics, int maxWidth) {
        int[] ends = clusterEnds(text);
        for (int i = ends.length - 1; i >= 0; i--) {
            String prefix = text.substring(0, ends[i]);
            String candidate = withEllipsis(prefix);
            if (candidate.length() > ELLIPSIS.length() && width(metrics, candidate) <= maxWidth) {
                return candidate;
            }
        }
        return "";
    }

    /**
     * {@code text} plus "…", without what would look wrong in front of the ellipsis: trailing white space, sentence
     * punctuation ({@code . , ; : ! ?}), hyphens and dashes, slashes and an existing "…" ("vergessen.…" becomes
     * "vergessen…", "Weihnachts-…" becomes "Weihnachts…"). Closing brackets and quotes stay.
     */
    public static String withEllipsis(String text) {
        int end = text.length();
        while (end > 0) {
            char c = text.charAt(end - 1);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || TRIM_BEFORE_ELLIPSIS.indexOf(c) >= 0) {
                end--;
            } else {
                break;
            }
        }
        return text.substring(0, end) + ELLIPSIS;
    }

    private static final String TRIM_BEFORE_ELLIPSIS = ".,;:!?-‐‑–—/·…";

    /**
     * A single-line text as the font can draw it ({@link #displayable}), shortened with an ellipsis to at most
     * {@code maxWidth} pixels ({@link #ellipsize}); "…" alone if no part of the text fits but the ellipsis does,
     * {@code ""} if not even that fits. {@code null} is {@code ""}.
     */
    public static String shorten(String text, FontMetrics metrics, int maxWidth) {
        text = displayable(text, metrics.getFont());
        if (text.isEmpty() || width(metrics, text) <= maxWidth) {
            return text;
        }
        String shortened = ellipsize(text, metrics, maxWidth);
        return shortened.isEmpty() && width(metrics, ELLIPSIS) <= maxWidth ? ELLIPSIS : shortened;
    }

    /**
     * Breaks a text into lines of at most {@code maxWidth} pixels: at line breaks of the text, then
     * at spaces; a single word that is too long is broken between characters.
     */
    public static List<String> wrap(String text, FontMetrics metrics, int maxWidth) {
        return wrap(text, metrics, maxWidth, (Hyphenator) null);
    }

    /**
     * Like {@link #wrap(String, FontMetrics, int)}; with {@code hyphenate} long words are hyphenated with the
     * German patterns (the default language), see {@link #wrap(String, FontMetrics, int, Hyphenator)}.
     */
    public static List<String> wrap(String text, FontMetrics metrics, int maxWidth, boolean hyphenate) {
        return wrap(text, metrics, maxWidth, hyphenate ? Hyphenator.german() : null);
    }

    /**
     * Like {@link #wrap(String, FontMetrics, int)}, hyphenating long words with the patterns of the locale's
     * language ({@link Hyphenator#forLocale}).
     */
    public static List<String> wrap(String text, FontMetrics metrics, int maxWidth, Locale locale) {
        return wrap(text, metrics, maxWidth, Hyphenator.forLocale(locale));
    }

    /**
     * Breaks a text into lines of at most {@code maxWidth} pixels; with a {@code hyphenator} a word that does not
     * fit on the rest of a line is hyphenated where its patterns allow it: the line takes the longest piece
     * that fits, after a hyphen or slash the word contains, or at a pattern point with an added {@code -}
     * ("Jahres-" / "hauptversammlung", "Weihnachts-" / "markt"; never "Ja-" / "hres..."). Only a word that is wider
     * than a whole line and has no fitting point is broken between grapheme clusters (at least two on each side
     * when there is room). Without a hyphenator, words are never hyphenated; a word wider than the line is broken
     * between characters.
     */
    public static List<String> wrap(String text, FontMetrics metrics, int maxWidth, Hyphenator hyphenator) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
            StringBuilder line = new StringBuilder();
            for (String word : paragraph.strip().split("\\s+")) {
                if (word.isEmpty()) {
                    continue;
                }
                String candidate = line.isEmpty() ? word : line + " " + word;
                if (width(metrics, candidate) <= maxWidth) {
                    line.setLength(0);
                    line.append(candidate);
                    continue;
                }
                LongWord rest = new LongWord(word, metrics);
                if (!line.isEmpty()) {
                    // with a hyphenator, a long word may start on the current line if a good piece of it fits there
                    Head head = hyphenator != null && !rest.fits(maxWidth)
                            ? hyphenHead(rest, maxWidth - width(metrics, line + " "), hyphenator, false)
                            : null;
                    if (head != null) {
                        lines.add(line + " " + head.piece());
                        rest.advance(head.consumed());
                    } else {
                        lines.add(line.toString());
                    }
                    line.setLength(0);
                }
                // the word alone: break it while it does not fit on a line of its own
                while (rest.remaining() > 1 && !rest.fits(maxWidth)) {
                    Head head = hyphenator == null ? null : hyphenHead(rest, maxWidth, hyphenator, true);
                    if (head == null) {
                        // break between grapheme clusters: as many as fit, at least one
                        int last = Math.max(rest.first, rest.maxFit(maxWidth, ""));
                        String piece = rest.piece(last);
                        head = new Head(piece, piece.length());
                    }
                    lines.add(head.piece());
                    rest.advance(head.consumed());
                }
                line.append(rest.rest());
            }
            lines.add(line.toString());
        }
        return lines;
    }

    /**
     * End offsets of the user-perceived characters (extended grapheme clusters, {@code \X}) of a text, so
     * that a break never separates an accent from its letter or splits an emoji sequence or a flag.
     */
    private static int[] clusterEnds(String text) {
        Matcher matcher = GRAPHEME.matcher(text);
        List<Integer> ends = new ArrayList<>();
        while (matcher.find()) {
            ends.add(matcher.end());
        }
        return ends.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * A word that is broken into lines: its grapheme clusters are found once, the rest is tracked by index, and the
     * longest fitting piece is found by galloping plus binary search over exact prefix widths. A line costs
     * O(piece length x log(piece length)) instead of measuring (and re-splitting) the whole rest of the word for every
     * candidate break, which made a 2000-letter word cubic.
     */
    private static final class LongWord {
        final String text;
        final int[] ends;
        final FontMetrics metrics;
        /** Index of the first cluster of the rest. */
        int first;

        LongWord(String text, FontMetrics metrics) {
            this.text = text;
            this.ends = clusterEnds(text);
            this.metrics = metrics;
        }

        int start() {
            return first == 0 ? 0 : ends[first - 1];
        }

        int remaining() {
            return ends.length - first;
        }

        String rest() {
            return text.substring(start());
        }

        /** The rest's clusters {@code first..last} (absolute cluster indexes). */
        String piece(int last) {
            return text.substring(start(), ends[last]);
        }

        int width(int last, String suffix) {
            return TextPainter.width(metrics, piece(last) + suffix);
        }

        boolean fits(int maxWidth) {
            return maxFit(maxWidth, "") == ends.length - 1;
        }

        /**
         * The largest cluster index {@code j >= first} such that the piece {@code first..j} plus {@code suffix} is at
         * most {@code maxWidth} wide, {@code first - 1} if not even one cluster fits.
         */
        int maxFit(int maxWidth, String suffix) {
            if (remaining() <= 0 || width(first, suffix) > maxWidth) {
                return first - 1;
            }
            int fit = first; // known to fit
            int step = 1;
            int miss = ends.length; // known not to fit (or past the end)
            while (true) {
                int probe = fit + step;
                if (probe >= ends.length) {
                    break;
                }
                if (width(probe, suffix) <= maxWidth) {
                    fit = probe;
                    step *= 2;
                } else {
                    miss = probe;
                    break;
                }
            }
            while (miss - fit > 1) {
                int middle = (fit + miss) >>> 1;
                if (width(middle, suffix) <= maxWidth) {
                    fit = middle;
                } else {
                    miss = middle;
                }
            }
            return fit;
        }

        /** Drops the first {@code chars} chars of the rest (always a cluster boundary). */
        void advance(int chars) {
            int target = start() + chars;
            int index = java.util.Arrays.binarySearch(ends, first, ends.length, target);
            first = index >= 0 ? index + 1 : -index - 1;
        }
    }

    /** First line piece of a word that is too long, and how many chars of the word it uses. */
    private record Head(String piece, int consumed) {
    }

    /**
     * The longest head of the rest of {@code word} that fits in {@code width}: after a hyphen or slash of the word, or
     * at a hyphenation point of the patterns plus an added hyphen (only for words of at most
     * {@link Hyphenator#MAX_WORD_LENGTH} clusters; longer ones are no words but codes or URLs). Only with
     * {@code mustBreak} (the word is wider than a whole line and starts it) letters plus an added hyphen anywhere (at
     * least two clusters on each side if the word is long enough). {@code null} if no such head fits (then the caller
     * moves the word to the next line or breaks plainly). Heads always end at a grapheme cluster boundary.
     */
    private static Head hyphenHead(LongWord word, int width, Hyphenator hyphenator, boolean mustBreak) {
        int count = word.remaining();
        if (width <= 0 || count < 2) {
            return null;
        }
        String text = word.text;
        int start = word.start();
        int first = word.first;
        int fitPlain = word.maxFit(width, "");
        Head best = null;
        // 1. an existing break opportunity: after '-' or '/' (not at the very start or end)
        for (int i = Math.min(fitPlain, word.ends.length - 2); i >= first + 1; i--) {
            char last = text.charAt(word.ends[i] - 1);
            if (last == '-' || last == '/' || last == '‐') {
                best = new Head(word.piece(i), word.ends[i] - start);
                break;
            }
        }
        int fitHyphen = word.maxFit(width, "-");
        // 2. a hyphenation point of the patterns, if it gives a longer head
        if (word.ends.length <= Hyphenator.MAX_WORD_LENGTH && fitHyphen >= first) {
            String rest = word.rest();
            int[] points = hyphenator.points(rest);
            int limit = word.ends[fitHyphen] - start;
            for (int i = points.length - 1; i >= 0; i--) {
                int end = points[i];
                if (best != null && end <= best.consumed()) {
                    break;
                }
                if (end > limit || java.util.Arrays.binarySearch(word.ends, first, word.ends.length, start + end) < 0) {
                    continue;
                }
                String piece = rest.substring(0, end) + "-";
                if (width(word.metrics, piece) <= width) {
                    best = new Head(piece, end);
                    break;
                }
            }
        }
        if (best != null || !mustBreak) {
            return best;
        }
        // 3. letters + "-": keep at least two clusters on both sides when the word has four or more
        int minHead = count >= 4 ? 2 : 1;
        int maxHead = count >= 4 ? count - 2 : count - 1;
        for (int i = Math.min(maxHead, fitPlain - first + 1); i >= minHead; i--) {
            int last = first + i - 1; // absolute index of the head's last cluster
            int lastStart = last == 0 ? 0 : word.ends[last - 1];
            if (!Character.isLetterOrDigit(text.codePointAt(lastStart))) {
                // after punctuation or a symbol no hyphen is added (fits: last <= fitPlain)
                return new Head(word.piece(last), word.ends[last] - start);
            }
            if (last <= fitHyphen) {
                return new Head(word.piece(last) + "-", word.ends[last] - start);
            }
        }
        return null;
    }

    /** Shown for a character of a script the font does not have (never a "tofu" box). */
    public static final String MISSING_GLYPH = "?";

    /**
     * The text as the font can draw it, without "tofu" boxes: per grapheme cluster, invisible format
     * characters (ZWJ, variation selectors) are dropped; a cluster the font cannot fully display is kept if it is
     * one code point a vector {@link Symbol} stands for ("♥", "★", "☀", "✓": drawn by {@link #drawString}, measured
     * by {@link #width}, as in the messages widget), dropped if it is another symbol or emoji ("🍝 Spaghetti"
     * becomes "Spaghetti"), otherwise (a letter of a script the font lacks) replaced by {@link #MISSING_GLYPH}.
     * Spaces left doubled by a dropped symbol are collapsed; a text of nothing but such symbols becomes
     * {@link #MISSING_GLYPH}. Apply it before measuring, so wrapping and ellipsis see what is drawn.
     */
    public static String displayable(String text, Font font) {
        if (text == null || text.isEmpty()) {
            return text == null ? "" : text;
        }
        if (font.canDisplayUpTo(text) == -1 && text.codePoints().noneMatch(TextPainter::isInvisibleFormat)) {
            return text; // the common case: nothing to do
        }
        StringBuilder out = new StringBuilder(text.length());
        boolean dropped = false;
        Matcher m = GRAPHEME.matcher(text);
        while (m.find()) {
            String cluster = m.group();
            StringBuilder visible = new StringBuilder(cluster.length());
            boolean displayable = true;
            boolean symbol = true;
            for (int i = 0; i < cluster.length(); ) {
                int cp = cluster.codePointAt(i);
                i += Character.charCount(cp);
                if (isInvisibleFormat(cp)) {
                    continue;
                }
                visible.appendCodePoint(cp);
                displayable &= font.canDisplay(cp);
                symbol &= isSymbolOrEmojiPart(cp);
            }
            if (displayable) {
                out.append(visible);
            } else if (visible.codePointCount(0, visible.length()) == 1 && isSymbol(visible.codePointAt(0), font)) {
                // drawn as a vector symbol by drawString/drawLine(s) (♥ ★ ☀ ✓ ...), measured by width
                out.append(visible);
            } else if (symbol) {
                dropped = true;
            } else {
                out.append(MISSING_GLYPH);
            }
        }
        String result = dropped ? out.toString().replaceAll(" {2,}", " ").strip() : out.toString();
        return result.isBlank() && !text.isBlank() ? MISSING_GLYPH : result;
    }

    private static boolean isInvisibleFormat(int cp) {
        return Character.getType(cp) == Character.FORMAT || (cp >= 0xFE00 && cp <= 0xFE0F)
                || (cp >= 0xE0100 && cp <= 0xE01EF);
    }

    /** Symbols, emoji and their modifiers (skin tones, keycap, regional indicators of flags). */
    private static boolean isSymbolOrEmojiPart(int cp) {
        int type = Character.getType(cp);
        return type == Character.OTHER_SYMBOL || type == Character.MATH_SYMBOL || type == Character.MODIFIER_SYMBOL
                || type == Character.DASH_PUNCTUATION || type == Character.ENCLOSING_MARK
                || type == Character.NON_SPACING_MARK || Character.isWhitespace(cp)
                || (cp >= 0x1F1E6 && cp <= 0x1F1FF) || (cp >= 0x1F300 && cp <= 0x1FAFF);
    }

    /**
     * Draws one line with the current font and color.
     *
     * @param x        left edge of the area
     * @param baseline y of the text baseline
     * @param width    width of the area the text is aligned in
     */
    public static void drawLine(Graphics2D g, String text, int x, int baseline, int width, Align align) {
        int textWidth = width(g.getFontMetrics(), text);
        int left = switch (align) {
            case LEFT -> x;
            case CENTER -> x + (width - textWidth) / 2;
            case RIGHT -> x + width - textWidth;
        };
        drawString(g, text, left, baseline);
    }

    /**
     * Whether a code point is drawn as a vector {@link Symbol} with this font: the font lacks it and a symbol stands
     * for it (♥ ★ ☀ ✓ ...).
     */
    public static boolean isSymbol(int codePoint, Font font) {
        return codePoint > 0x7F && !font.canDisplay(codePoint) && Symbol.of(codePoint).isPresent();
    }

    /** Advance of a symbol code point in a font: {@link Symbol#advance} for its size. */
    private static int symbolAdvance(int codePoint, Font font) {
        return Symbol.of(codePoint).orElseThrow().advance(font.getSize2D());
    }

    /**
     * Width of a text as {@link #drawString} draws it: like {@link FontMetrics#stringWidth}, with the advance of the
     * vector symbol for every code point the font lacks but a {@link Symbol} stands for. Use it instead of
     * {@code stringWidth} for user text that went through {@link #displayable}.
     */
    public static int width(FontMetrics metrics, String text) {
        Font font = metrics.getFont();
        if (text.isEmpty() || font.canDisplayUpTo(text) == -1) {
            return metrics.stringWidth(text);
        }
        int width = 0;
        int start = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int next = i + Character.charCount(cp);
            if (isSymbol(cp, font)) {
                width += metrics.stringWidth(text.substring(start, i)) + symbolAdvance(cp, font);
                start = next;
            }
            i = next;
        }
        return width + metrics.stringWidth(text.substring(start));
    }

    /**
     * Draws a text with the current font and color like {@link Graphics2D#drawString(String, int, int)}, but code
     * points the font lacks and a {@link Symbol} stands for (♥ ★ ☀ ...) are drawn as that vector symbol in the size
     * of the text, the same as in the messages widget. Text without such code points is drawn unchanged.
     */
    public static void drawString(Graphics2D g, String text, int x, int baseline) {
        Font font = g.getFont();
        if (text.isEmpty() || font.canDisplayUpTo(text) == -1) {
            g.drawString(text, x, baseline);
            return;
        }
        FontMetrics metrics = g.getFontMetrics();
        int left = x;
        int start = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int next = i + Character.charCount(cp);
            if (isSymbol(cp, font)) {
                String run = text.substring(start, i);
                if (!run.isEmpty()) {
                    g.drawString(run, left, baseline);
                    left += metrics.stringWidth(run);
                }
                java.awt.Stroke stroke = g.getStroke();
                Symbol.of(cp).orElseThrow().paint(g, left, baseline, font.getSize2D(), font.isBold());
                g.setStroke(stroke);
                left += symbolAdvance(cp, font);
                start = next;
            }
            i = next;
        }
        if (start < text.length()) {
            g.drawString(text.substring(start), left, baseline);
        }
    }

    /**
     * Draws lines top-down into an area with the current font and color. Lines that do not fit in
     * the height are left out; the last visible line then ends with an ellipsis.
     *
     * @return the y coordinate below the last drawn line
     */
    public static int drawLines(Graphics2D g, List<String> lines, Rectangle area, Align align) {
        FontMetrics metrics = g.getFontMetrics();
        int lineHeight = metrics.getHeight();
        int visible = Math.max(0, Math.min(lines.size(), area.height / Math.max(1, lineHeight)));
        int y = area.y;
        for (int i = 0; i < visible; i++) {
            String line = lines.get(i);
            if (i == visible - 1 && visible < lines.size()) {
                line = truncated(line, metrics, area.width);
            } else {
                line = ellipsize(line, metrics, area.width);
            }
            drawLine(g, line, area.x, y + metrics.getAscent(), area.width, align);
            y += lineHeight;
        }
        return y;
    }
}
