package dev.inkboard.messages.render;

import dev.inkboard.spi.render.Symbol;
import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.doc.Paragraph;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.doc.Run;
import dev.inkboard.messages.doc.TextSize;
import dev.inkboard.messages.render.RichTextRenderer.Options;
import dev.inkboard.messages.render.RichTextRenderer.VerticalAlign;
import dev.inkboard.spi.render.BundledFonts;
import java.awt.Rectangle;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Structural tests of the rich-text renderer: styles, wrapping, alignment, shrink to fit, glyph fallbacks. */
class RichTextRendererTest {

    private static final Options TOP_LEFT = new Options(40, 14, null, VerticalAlign.TOP, Locale.GERMANY);

    private static Canvas one(Run run, int width, int height) {
        return Canvas.render(width, height, new Rectangle(0, 0, width, height),
                RichDocument.of(Paragraph.of(Align.LEFT, run)), TOP_LEFT);
    }

    private static Run run(String text, boolean bold, boolean italic, boolean underline, TextSize size) {
        return new Run(text, bold, italic, underline, size);
    }

    @Test
    void boldUsesTheHeavierFace() {
        Canvas regular = one(Run.plain("Willkommen zuhause"), 800, 100);
        Canvas bold = one(run("Willkommen zuhause", true, false, false, TextSize.M), 800, 100);
        assertThat(bold.inkCount()).isGreaterThan(regular.inkCount() * 13 / 10);
        assertThat(bold.darkBounds().width).isGreaterThan(regular.darkBounds().width);
    }

    @Test
    void italicIsShearedToTheRight() {
        Canvas regular = one(Run.plain("lllll"), 400, 100);
        Canvas italic = one(run("lllll", false, true, false, TextSize.M), 400, 100);
        Rectangle r = regular.darkBounds();
        Rectangle i = italic.darkBounds();
        // the tops of the stems lean right: the ink of the top rows starts further right than in regular text
        int regularTop = firstInkX(regular, r.y + 2);
        int italicTop = firstInkX(italic, i.y + 2);
        int regularBottom = firstInkX(regular, r.y + r.height - 3);
        int italicBottom = firstInkX(italic, i.y + i.height - 3);
        assertThat(regularTop - regularBottom).isBetween(-1, 1);
        assertThat(italicTop - italicBottom).isGreaterThanOrEqualTo(4);
        assertThat(italic.inkCount()).isBetween(regular.inkCount() * 8 / 10, regular.inkCount() * 12 / 10);
    }

    private static int firstInkX(Canvas canvas, int y) {
        for (int x = 0; x < canvas.image.getWidth(); x++) {
            if (canvas.ink(x, y)) {
                return x;
            }
        }
        return -1;
    }

    @Test
    void underlineIsALineBelowTheBaseline() {
        Canvas plain = one(Run.plain("unterstrichen"), 600, 100);
        Canvas underlined = one(run("unterstrichen", false, false, true, TextSize.M), 600, 100);
        Rectangle text = plain.darkBounds();
        int longestPlain = 0;
        int longestUnderlined = 0;
        for (int y = 0; y < 100; y++) {
            longestPlain = Math.max(longestPlain, plain.longestRun(y));
            longestUnderlined = Math.max(longestUnderlined, underlined.longestRun(y));
        }
        // no row of plain text is inked across the word; the underline is
        assertThat(longestPlain).isLessThan(text.width / 3);
        assertThat(longestUnderlined).isGreaterThan(text.width * 9 / 10);
        assertThat(underlined.darkBounds().y + underlined.darkBounds().height).isGreaterThan(text.y + text.height - 6);
    }

    @Test
    void sizesAreRelativeSteps() {
        int previous = 0;
        for (TextSize size : TextSize.values()) {
            Canvas canvas = one(run("Hallo", false, false, false, size), 1000, 300);
            int height = canvas.darkBounds().height;
            assertThat(height).as(size.name()).isGreaterThan(previous);
            previous = height;
        }
        assertThat(TextSize.XL.factor() / TextSize.S.factor()).isGreaterThan(2);
    }

    @Test
    void longParagraphsWrapAtSpacesAndNeverLeaveTheWidth() {
        RichDocument text = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain(
                "Liebe Anna, wir wünschen dir einen wunderschönen Tag und viel Freude mit deinen Freunden!")));
        Canvas canvas = Canvas.render(600, 400, new Rectangle(50, 0, 300, 400), text, TOP_LEFT);
        Rectangle ink = canvas.inkBounds();
        assertThat(canvas.result.lines()).isGreaterThan(3);
        assertThat(canvas.result.truncated()).isFalse();
        assertThat(ink.x).isGreaterThanOrEqualTo(50);
        assertThat(ink.x + ink.width).isLessThanOrEqualTo(350);
    }

    @Test
    void slantedItalicGlyphsStayInsideTheBoxAtBothLineEnds() {
        // tall letters at the end (overhang to the right) and descenders at the start (to the left), all sizes
        for (Align align : Align.values()) {
            for (int base = 20; base <= 120; base += 25) {
                RichDocument text = RichDocument.of(Paragraph.of(align,
                        new Run("jg fühlt Wolf jgf Kuchen HELL jjj", false, true, false, TextSize.XL)));
                Rectangle area = new Rectangle(60, 10, 320, 800);
                Canvas canvas = Canvas.render(440, 820, area, text,
                        new Options(base, 12, null, VerticalAlign.TOP, Locale.GERMANY));
                Rectangle ink = canvas.inkBounds();
                assertThat(ink.x).as("%s %d: left %s", align, base, ink).isGreaterThanOrEqualTo(area.x);
                assertThat(ink.x + ink.width).as("%s %d: right %s", align, base, ink)
                        .isLessThanOrEqualTo(area.x + area.width);
            }
        }
    }

    @Test
    void aWordLongerThanTheLineIsBrokenBetweenCharacters() {
        RichDocument word = RichDocument.of(Paragraph.of(Align.LEFT,
                Run.plain("Donaudampfschifffahrtsgesellschaftskapitänsmütze")));
        Canvas canvas = Canvas.render(400, 600, new Rectangle(100, 0, 200, 600), word, TOP_LEFT);
        assertThat(canvas.result.lines()).isGreaterThan(1);
        Rectangle ink = canvas.inkBounds();
        assertThat(ink.x).isGreaterThanOrEqualTo(100);
        assertThat(ink.x + ink.width).isLessThanOrEqualTo(300);
    }

    @Test
    void aWordLongerThanTheLineIsHyphenatedAtPatternPoints() {
        // M9 D: with the same Hyphenator as the other widgets, never "Do" / "naudampf…" mid-syllable
        String text = "Donaudampfschifffahrtsgesellschaftskapitänsmütze";
        RichDocument word = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain(text)));
        RichTextRenderer.Layout layout = layout(word, new Rectangle(0, 0, 200, 600),
                new Options(20, 20, null, VerticalAlign.TOP, Locale.GERMANY));
        assertThat(layout.truncated).isFalse();
        assertThat(layout.lines).hasSizeGreaterThan(1);
        java.util.Set<Integer> points = new java.util.HashSet<>();
        for (int p : dev.inkboard.spi.render.Hyphenator.german().points(text)) {
            points.add(p);
        }
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < layout.lines.size(); i++) {
            StringBuilder line = new StringBuilder();
            for (RichTextRenderer.Cell cell : layout.lines.get(i).cells) {
                line.append(cell.glyph.text());
            }
            if (i < layout.lines.size() - 1) {
                assertThat(line.toString()).as("line %d", i).endsWith("-");
                line.setLength(line.length() - 1);
                joined.append(line);
                assertThat(points).as("break after %s", joined).contains(joined.length());
            } else {
                joined.append(line);
            }
            assertThat(layout.lines.get(i).width()).isLessThanOrEqualTo(200);
        }
        assertThat(joined.toString()).isEqualTo(text);

        // English text uses the English patterns
        String english = "incomprehensibilities";
        RichTextRenderer.Layout en = layout(RichDocument.of(Paragraph.of(Align.LEFT, Run.plain(english))),
                new Rectangle(0, 0, 120, 600), new Options(20, 20, null, VerticalAlign.TOP, Locale.UK));
        StringBuilder first = new StringBuilder();
        for (RichTextRenderer.Cell cell : en.lines.getFirst().cells) {
            first.append(cell.glyph.text());
        }
        assertThat(first.toString()).endsWith("-");
        int[] enPoints = dev.inkboard.spi.render.Hyphenator.english().points(english);
        assertThat(java.util.Arrays.stream(enPoints).boxed().toList()).contains(first.length() - 1);
    }

    /**
     * Whole-codebase review 2026-12-07: with synthesized italic a cluster with stacked marks leans far past its
     * advance; a narrow cell ("j") after it must not hide that overhang from the line width (only the last
     * cell's overhang used to count), or right-aligned text overflows its area.
     */
    @Test
    void italicStackedMarksBeforeANarrowCellStayInsideTheArea() {
        for (int width = 300; width <= 420; width += 6) {
            RichDocument document = RichDocument.of(new Paragraph(Align.RIGHT, false,
                    List.of(run("é 🎉 x́̂̃j ", false, true, false, TextSize.XL))));
            Rectangle area = new Rectangle(60, 60, width, 148);
            Canvas canvas = Canvas.render(width + 160, 280, area, document,
                    new Options(90, 9, null, VerticalAlign.CENTER, Locale.GERMANY));

            assertThat(area.contains(canvas.inkBounds())).as("width %d: ink %s inside %s", width, canvas.inkBounds(),
                    area).isTrue();
        }
    }

    @Test
    void aLongTextShrinksToFitWithoutOverflow() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            text.append("Ein langer Text mit Umlauten: Grüße aus Lauffen, Äpfel, Öl und Brötchen. ");
        }
        RichDocument document = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain(text.toString().strip())));
        Rectangle area = new Rectangle(40, 30, 500, 400);
        Canvas canvas = Canvas.render(580, 460, area, document, new Options(48, 12, null, VerticalAlign.TOP, Locale.GERMANY));

        assertThat(canvas.result.baseSize()).isLessThan(48f).isGreaterThanOrEqualTo(12f);
        assertThat(canvas.result.truncated()).isFalse();
        assertThat(canvas.result.height()).isLessThanOrEqualTo(area.height);
        assertThat(area.contains(canvas.inkBounds())).as("ink %s inside %s", canvas.inkBounds(), area).isTrue();
    }

    @Test
    void belowTheMinimumSizeTheLastLineIsEllipsized() {
        String text = "Dieser Text ist viel zu lang für das kleine Feld und wird darum am Ende abgeschnitten. ".repeat(20);
        RichDocument document = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain(text.strip())));
        Rectangle area = new Rectangle(20, 20, 300, 90);
        Canvas canvas = Canvas.render(340, 130, area, document, new Options(40, 20, null, VerticalAlign.TOP, Locale.GERMANY));

        assertThat(canvas.result.truncated()).isTrue();
        assertThat(canvas.result.baseSize()).isEqualTo(20f);
        assertThat(canvas.result.lines()).isGreaterThanOrEqualTo(2);
        assertThat(area.contains(canvas.inkBounds())).as("ink %s inside %s", canvas.inkBounds(), area).isTrue();
        RichTextRenderer.Layout layout = layout(document, area, new Options(40, 20, null, VerticalAlign.TOP, Locale.GERMANY));
        RichTextRenderer.Line last = layout.lines.getLast();
        assertThat(last.ellipsis).isTrue();
        assertThat(last.ellipsisCell.glyph.text()).isEqualTo("…");
        assertThat(last.indent + last.width()).isLessThanOrEqualTo(area.width);
    }

    @Test
    void theEllipsisNeverFollowsAFullStop() {
        // M9 D gallery finding "vergessen.…": the kept line ends with a sentence, the next paragraph is cut
        RichDocument document = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain("Bitte nicht vergessen.")),
                Paragraph.of(Align.LEFT, Run.plain("Morgen früh kommt der Schornsteinfeger, bitte aufmachen.")));
        Options options = new Options(20, 20, null, VerticalAlign.TOP, Locale.GERMANY);
        Rectangle area = new Rectangle(0, 0, 600, 30);
        RichTextRenderer.Layout layout = layout(document, area, options);

        assertThat(layout.truncated).isTrue();
        RichTextRenderer.Line last = layout.lines.getLast();
        assertThat(last.ellipsis).isTrue();
        assertThat(last.ellipsisCell).isNotNull();
        StringBuilder text = new StringBuilder();
        for (RichTextRenderer.Cell cell : last.cells) {
            text.append(cell.glyph == null ? "" : cell.glyph.text());
        }
        assertThat(text.toString()).isEqualTo("Bitte nicht vergessen");
    }

    @Test
    void aTinyAreaDrawsNothingRatherThanOverflowing() {
        RichDocument document = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain("Hallo")));
        Rectangle area = new Rectangle(10, 10, 100, 5);
        Canvas canvas = Canvas.render(120, 30, area, document, new Options(40, 20, null, VerticalAlign.TOP, Locale.GERMANY));
        assertThat(canvas.inkBounds()).isNull();
        assertThat(canvas.result.truncated()).isTrue();
    }

    @Test
    void aWidgetTooNarrowForOneLetterShowsAnEllipsisNotNothing() {
        RichDocument document = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain("WWW")));
        // narrower than a W at the minimum size (20 px), wide enough for "…"
        java.awt.image.BufferedImage scratch = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_BYTE_GRAY);
        java.awt.Graphics2D measure = scratch.createGraphics();
        dev.inkboard.spi.render.TextPainter.applyHints(measure);
        java.awt.FontMetrics fm = measure.getFontMetrics(dev.inkboard.spi.render.BundledFonts.get().regular(20));
        int letter = fm.stringWidth("W");
        int ellipsis = fm.stringWidth("\u2026");
        measure.dispose();
        assertThat(ellipsis + 1).isLessThan(letter);
        Rectangle area = new Rectangle(10, 10, ellipsis + 1, 100);
        Canvas canvas = Canvas.render(40, 120, area, document, new Options(40, 20, null, VerticalAlign.TOP, Locale.GERMANY));
        assertThat(canvas.result.truncated()).as("%s, W=%d, ...=%d, area %s", canvas.result, letter, ellipsis, area).isTrue();
        assertThat(canvas.result.lines()).isEqualTo(1);
        assertThat(canvas.inkBounds()).isNotNull();
        assertThat(area.contains(canvas.inkBounds())).as("ink %s inside %s", canvas.inkBounds(), area).isTrue();
    }

    @Test
    void repeatedRendersReuseTheLayout() {
        RichDocument document = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain("Layout-Cache " + System.nanoTime())));
        Rectangle area = new Rectangle(0, 0, 300, 200);
        Canvas first = Canvas.render(300, 200, area, document, TOP_LEFT);
        int cached = RichTextRenderer.cachedLayouts();
        Canvas second = Canvas.render(300, 200, area, document, TOP_LEFT);
        assertThat(RichTextRenderer.cachedLayouts()).isEqualTo(cached);
        assertThat(second.result).isEqualTo(first.result);
        assertThat(second.inkBounds()).isEqualTo(first.inkBounds());
    }

    @Test
    void paragraphAlignmentAndOverride() {
        RichDocument centered = RichDocument.of(Paragraph.of(Align.CENTER, Run.plain("Mitte")));
        Rectangle area = new Rectangle(0, 0, 800, 100);
        Rectangle ink = Canvas.render(800, 100, area, centered, TOP_LEFT).darkBounds();
        assertThat(Math.abs(ink.x + ink.width / 2 - 400)).isLessThan(8);

        RichDocument right = RichDocument.of(Paragraph.of(Align.RIGHT, Run.plain("Rechts")));
        ink = Canvas.render(800, 100, area, right, TOP_LEFT).darkBounds();
        assertThat(800 - (ink.x + ink.width)).isLessThan(8);

        // the widget's override wins over the paragraph's own alignment
        ink = Canvas.render(800, 100, area, right, new Options(40, 14, Align.LEFT, VerticalAlign.TOP, Locale.GERMANY))
                .darkBounds();
        assertThat(ink.x).isLessThan(8);
    }

    @Test
    void verticalCenter() {
        RichDocument document = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain("Hallo")));
        Rectangle ink = Canvas.render(400, 400, new Rectangle(0, 0, 400, 400), document,
                new Options(40, 14, null, VerticalAlign.CENTER, Locale.GERMANY)).darkBounds();
        assertThat(Math.abs(ink.y + ink.height / 2 - 200)).isLessThan(20);
    }

    @Test
    void bulletsAreDrawnLeftOfTheIndentedText() {
        RichDocument list = RichDocument.of(Paragraph.bullet(Run.plain("Erstens")), Paragraph.bullet(Run.plain("Zweitens")));
        RichDocument plain = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain("Erstens")),
                Paragraph.of(Align.LEFT, Run.plain("Zweitens")));
        Canvas withBullets = Canvas.render(600, 200, new Rectangle(0, 0, 600, 200), list, TOP_LEFT);
        Canvas without = Canvas.render(600, 200, new Rectangle(0, 0, 600, 200), plain, TOP_LEFT);
        int indent = 40;
        // something (the dot) is left of where the text begins, and the text moved right by the indent
        assertThat(withBullets.inkCount(new Rectangle(0, 0, indent - 4, 200))).isGreaterThan(20);
        assertThat(without.inkCount(new Rectangle(0, 0, 2, 200))).isZero();
        assertThat(withBullets.darkBounds().width).isGreaterThan(without.darkBounds().width + indent / 2);
    }

    @Test
    void umlautsAndTheHeartRenderWithoutPlaceholder() {
        RichDocument greeting = RichDocument.of(Paragraph.of(Align.CENTER, Run.plain("Schöne Grüße ♥ ÄÖÜß")));
        assertThat(Glyphs.unsupported(greeting, BundledFonts.get())).isEmpty();
        assertThat(Glyphs.substituted(greeting, BundledFonts.get())).containsExactly("♥");
        Canvas canvas = Canvas.render(900, 120, new Rectangle(0, 0, 900, 120), greeting, TOP_LEFT);
        assertThat(canvas.inkCount()).isGreaterThan(500);
    }

    @Test
    void theHeartIsAFilledVectorShape() {
        Canvas heart = one(Run.plain("♥"), 100, 100);
        Canvas placeholder = one(Run.plain("🎉"), 100, 100);
        Rectangle box = heart.darkBounds();
        // filled: the middle of the heart is inked
        assertThat(heart.ink(box.x + box.width / 2, box.y + box.height / 2)).isTrue();
        assertThat(box.width).isBetween(15, 45);
        assertThat(placeholder.inkCount()).isPositive();
    }

    @Test
    void graphemeClustersAreReplacedAsAWhole() {
        assertThat(Glyphs.clusters("👍🏽🇩🇪e\u0301👨\u200d👩\u200d👧")).containsExactly("👍🏽", "🇩🇪", "e\u0301",
                "👨\u200d👩\u200d👧");
        java.awt.Font font = BundledFonts.get().regular(20f);
        assertThat(Glyphs.classify("👍🏽", font).symbol()).isEqualTo(Symbol.PLACEHOLDER);
        assertThat(Glyphs.classify("❤\ufe0f", font).symbol()).isEqualTo(Symbol.HEART);
        assertThat(Glyphs.classify("★", font).symbol()).isEqualTo(Symbol.STAR);
        assertThat(Glyphs.classify("☀", font).symbol()).isEqualTo(Symbol.SUN);
        assertThat(Glyphs.classify("ä", font).isText()).isTrue();
        assertThat(Glyphs.classify("e\u0301", font).isText()).isTrue();
        assertThat(Glyphs.classify("\u200d", font).isEmpty()).isTrue();
        RichDocument mixed = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain("ok 🎉 👍🏽 🎉 שלום 😀")));
        assertThat(Glyphs.unsupported(mixed, BundledFonts.get())).containsExactly("🎉", "👍🏽", "ש", "ל", "ו", "ם");
        // the grinning face has a vector fallback (smiley)
        assertThat(Glyphs.substituted(mixed, BundledFonts.get())).containsExactly("😀");
    }

    @Test
    void anEllipsisNeverSplitsAGraphemeCluster() {
        String flags = "🇩🇪🇫🇷🇮🇹🇪🇸🇬🇧🇳🇱🇧🇪🇦🇹🇨🇭🇩🇰".repeat(10);
        RichDocument document = RichDocument.of(Paragraph.of(Align.LEFT, Run.plain(flags)));
        Rectangle area = new Rectangle(0, 0, 150, 30);
        RichTextRenderer.Layout layout = layout(document, area, new Options(20, 20, null, VerticalAlign.TOP, Locale.GERMANY));
        List<String> clusters = Glyphs.clusters(flags);
        for (RichTextRenderer.Line line : layout.lines) {
            for (RichTextRenderer.Cell cell : line.cells) {
                assertThat(clusters).contains(cell.glyph.cluster());
            }
        }
        assertThat(layout.truncated).isTrue();
    }

    @Test
    void onlyTheSixteenGraysOfThePaletteAreUsed() {
        RichDocument document = RichDocument.of(
                Paragraph.of(Align.CENTER, new Run("Willkommen", true, false, false, TextSize.XL)),
                Paragraph.of(Align.CENTER, new Run("zuhause ", false, true, true, TextSize.L), Run.plain("♥ ★ ☀")),
                Paragraph.bullet(new Run("klein", false, false, false, TextSize.S)));
        Canvas canvas = Canvas.render(700, 500, new Rectangle(0, 0, 700, 500), document, TOP_LEFT);
        assertThat(canvas.grays()).hasSizeLessThanOrEqualTo(16).contains(0, 255);
    }

    @Test
    void renderingIsDeterministic() {
        RichDocument document = RichDocument.of(
                Paragraph.of(Align.CENTER, new Run("Guten Morgen", true, true, true, TextSize.XL)),
                Paragraph.bullet(Run.plain("Frühstück ♥")));
        byte[] first = Canvas.render(500, 300, new Rectangle(10, 10, 480, 280), document, TOP_LEFT).pixels();
        byte[] second = Canvas.render(500, 300, new Rectangle(10, 10, 480, 280), document, TOP_LEFT).pixels();
        assertThat(second).isEqualTo(first);
    }

    @Test
    void emptyDocumentsDrawNothing() {
        Canvas canvas = Canvas.render(200, 100, new Rectangle(0, 0, 200, 100),
                RichDocument.of(Paragraph.of(Align.LEFT), Paragraph.of(Align.LEFT)), TOP_LEFT);
        assertThat(canvas.inkBounds()).isNull();
        assertThat(canvas.result.lines()).isZero();
    }

    @Test
    void lineBreaksInsideAParagraph() {
        Canvas oneLine = one(Run.plain("Hallo Welt"), 600, 300);
        Canvas twoLines = one(Run.plain("Hallo\nWelt"), 600, 300);
        assertThat(oneLine.result.lines()).isEqualTo(1);
        assertThat(twoLines.result.lines()).isEqualTo(2);
        assertThat(twoLines.darkBounds().height).isGreaterThan(oneLine.darkBounds().height * 3 / 2);
    }

    static RichTextRenderer.Layout layout(RichDocument document, Rectangle area, Options options) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(10, 10,
                java.awt.image.BufferedImage.TYPE_BYTE_GRAY);
        java.awt.Graphics2D g = image.createGraphics();
        dev.inkboard.spi.render.TextPainter.applyHints(g);
        try {
            return RichTextRenderer.fit(g, area, document, options, BundledFonts.get());
        } finally {
            g.dispose();
        }
    }
}
