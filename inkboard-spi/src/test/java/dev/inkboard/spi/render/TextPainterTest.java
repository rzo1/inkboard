package dev.inkboard.spi.render;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TextPainterTest {

    private BufferedImage image;
    private Graphics2D g;
    private Font font;

    @BeforeEach
    void setUp() {
        image = new BufferedImage(400, 200, BufferedImage.TYPE_BYTE_GRAY);
        g = image.createGraphics();
        TextPainter.applyHints(g);
        font = BundledFonts.get().regular(24f);
    }

    @AfterEach
    void tearDown() {
        g.dispose();
    }

    @Test
    void theBundledFontHasTheGermanCharacters() {
        assertThat(font.getFamily()).isEqualTo(BundledFonts.FAMILY);
        assertThat(font.canDisplayUpTo("ÄÖÜäöüß €°")).isEqualTo(-1);
        assertThat(BundledFonts.get().bold(10f).getFontName(java.util.Locale.ROOT)).contains("Bold");
    }

    @Test
    void wrapKeepsEveryWordAndRespectsTheWidth() {
        FontMetrics metrics = g.getFontMetrics(font);
        String text = "Frühstück für die Großeltern in der Küche um halb acht\nZweiter Absatz";

        List<String> lines = TextPainter.wrap(text, metrics, 200);

        assertThat(lines).hasSizeGreaterThan(2);
        assertThat(lines).allSatisfy(line -> assertThat(metrics.stringWidth(line)).isLessThanOrEqualTo(200));
        assertThat(String.join(" ", lines)).isEqualTo(text.replace('\n', ' '));
        assertThat(lines.getLast()).isEqualTo("Zweiter Absatz");
    }

    @Test
    void aWordLongerThanTheLineIsBroken() {
        FontMetrics metrics = g.getFontMetrics(font);
        String word = "Donaudampfschifffahrtsgesellschaftskapitänsmütze";

        List<String> lines = TextPainter.wrap(word, metrics, 120);

        assertThat(lines).hasSizeGreaterThan(1);
        assertThat(String.join("", lines)).isEqualTo(word);
        assertThat(lines).allSatisfy(line -> assertThat(metrics.stringWidth(line)).isLessThanOrEqualTo(120));
    }

    @Test
    void hyphenatedWrapBreaksWordsWithAHyphenAndKeepsWordsThatFitWhole() {
        FontMetrics metrics = g.getFontMetrics(font);
        String word = "Donaudampfschifffahrtsgesellschaftskapitänsmütze";

        List<String> lines = TextPainter.wrap(word, metrics, 120, true);

        assertThat(lines).hasSizeGreaterThan(1);
        assertThat(lines.subList(0, lines.size() - 1)).allSatisfy(line -> assertThat(line).endsWith("-"));
        assertThat(lines).allSatisfy(line -> assertThat(metrics.stringWidth(line)).isLessThanOrEqualTo(120));
        assertThat(lines).allSatisfy(line -> assertThat(line.replace("-", "").codePointCount(0,
                line.replace("-", "").length())).isGreaterThanOrEqualTo(2));
        assertThat(String.join("", lines.stream().map(line -> line.substring(0, line.length()
                - (line.endsWith("-") ? 1 : 0))).toList())).isEqualTo(word);
        // a word that fits on a line of its own moves down instead of being split
        int narrow = metrics.stringWidth("Weihnachtsfeier") + 1;
        assertThat(TextPainter.wrap("Weihnachtsfeier Büro", metrics, narrow, true))
                .containsExactly("Weihnachtsfeier", "Büro");
        // an existing hyphen is the preferred break, without adding another
        int upToHyphen = metrics.stringWidth("Weihnachts-") + 2;
        assertThat(TextPainter.wrap("Weihnachts-Markt", metrics, upToHyphen, true).getFirst())
                .isEqualTo("Weihnachts-");
        // the default wrap is unchanged (other modules rely on it)
        assertThat(String.join("", TextPainter.wrap(word, metrics, 120))).isEqualTo(word);
        // no room for a letter and a hyphen: plain character breaks, nothing lost
        assertThat(String.join("", TextPainter.wrap("WWW", metrics, metrics.stringWidth("W"), true))).isEqualTo("WWW");
    }

    @Test
    void ellipsizeShortensWithAnEllipsis() {
        FontMetrics metrics = g.getFontMetrics(font);

        assertThat(TextPainter.ellipsize("kurz", metrics, 300)).isEqualTo("kurz");
        String shortened = TextPainter.ellipsize("Ein sehr langer Titel über die Woche", metrics, 150);
        assertThat(shortened).endsWith("…");
        assertThat(metrics.stringWidth(shortened)).isLessThanOrEqualTo(150);
    }

    @Test
    void ellipsizeNeverSplitsAGraphemeCluster() {
        FontMetrics metrics = g.getFontMetrics(font);
        String text = "é".repeat(40); // "é" as e + combining acute

        for (int width = 0; width < metrics.stringWidth(text); width += 7) {
            String shortened = TextPainter.ellipsize(text, metrics, width);
            assertThat(shortened).doesNotStartWith("́").doesNotContain("e…");
        }
        assertThat(TextPainter.shorten(null, metrics, 100)).isEmpty();
        assertThat(TextPainter.shorten("Weihnachtsmarkt", metrics, metrics.stringWidth("…"))).isEqualTo("…");
    }

    @Test
    void fitShrinksTheFontUntilTheTextFits() {
        Font fitted = TextPainter.fit(g, font, "Größenänderung", 100, 60f, 8f);

        assertThat(fitted.getSize2D()).isLessThan(60f).isGreaterThanOrEqualTo(8f);
        assertThat(g.getFontMetrics(fitted).stringWidth("Größenänderung")).isLessThanOrEqualTo(100);
        assertThat(TextPainter.fit(g, font, "x".repeat(500), 10, 30f, 8f).getSize2D()).isEqualTo(8f);
    }

    // ---- M8 adversary r1: symbols the font lacks are drawn as the messages widget's vector symbols -------------

    @Test
    void displayableKeepsTheSymbolsThatHaveAVectorFallback() {
        assertThat(TextPainter.displayable("Hab dich lieb ♥", font)).isEqualTo("Hab dich lieb ♥");
        // emoji presentation selector dropped, the heart stays
        assertThat(TextPainter.displayable("❤️ Oma", font)).isEqualTo("❤ Oma");
        assertThat(TextPainter.displayable("★ ☀ ✓", font)).isEqualTo("★ ☀ ✓");
        // no vector fallback: dropped as before; a letter of another script: "?"
        assertThat(TextPainter.displayable("🍝 Spaghetti", font)).isEqualTo("Spaghetti");
        assertThat(TextPainter.displayable("中", font)).isEqualTo(TextPainter.MISSING_GLYPH);
    }

    @Test
    void widthCountsTheSymbolAdvance() {
        FontMetrics metrics = g.getFontMetrics(font);
        assertThat(TextPainter.width(metrics, "Hab ♥"))
                .isEqualTo(metrics.stringWidth("Hab ") + Symbol.HEART.advance(24f));
        assertThat(TextPainter.width(metrics, "Hallo")).isEqualTo(metrics.stringWidth("Hallo"));
    }

    @Test
    void drawStringDrawsTheVectorSymbolNotAMissingGlyphBox() {
        BufferedImage drawn = blank();
        Graphics2D a = drawn.createGraphics();
        TextPainter.applyHints(a);
        a.setColor(java.awt.Color.BLACK);
        a.setFont(font);
        TextPainter.drawString(a, "♥", 20, 60);
        a.dispose();

        BufferedImage expected = blank();
        Graphics2D b = expected.createGraphics();
        TextPainter.applyHints(b);
        b.setColor(java.awt.Color.BLACK);
        Symbol.HEART.paint(b, 20, 60, 24f, false);
        b.dispose();

        assertThat(pixels(drawn)).isEqualTo(pixels(expected));
        assertThat(ink(drawn)).isGreaterThan(20);
    }

    private static BufferedImage blank() {
        BufferedImage image = new BufferedImage(120, 100, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, 120, 100);
        g.dispose();
        return image;
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRaster().getPixels(0, 0, image.getWidth(), image.getHeight(), (int[]) null);
    }

    private static long ink(BufferedImage image) {
        return java.util.Arrays.stream(pixels(image)).filter(v -> v < 128).count();
    }
}
