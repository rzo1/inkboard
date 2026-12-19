package dev.inkboard.mealplan.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.render.BundledFonts;
import dev.inkboard.spi.render.TextPainter;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Pixel fitting never splits a grapheme cluster. */
class GraphemeTextTest {

    private static final Pattern GRAPHEME = Pattern.compile("\\X");
    private static final FontMetrics METRICS;

    static {
        Graphics2D g = new BufferedImage(1, 1, BufferedImage.TYPE_BYTE_GRAY).createGraphics();
        METRICS = g.getFontMetrics(BundledFonts.get().regular(24));
        g.dispose();
    }

    /** True if {@code prefix} (without a trailing ellipsis) ends on a grapheme boundary of {@code text}. */
    private static boolean endsOnBoundary(String text, String prefix) {
        String p = prefix.endsWith(GraphemeText.ELLIPSIS) ? prefix.substring(0, prefix.length() - 1) : prefix;
        p = p.stripTrailing();
        if (p.isEmpty()) {
            return true;
        }
        Matcher m = GRAPHEME.matcher(text);
        while (m.find()) {
            if (m.end() == p.length()) {
                return text.startsWith(p);
            }
        }
        return false;
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Créme brûlée mit Erdbeeren und Sahne",
            "Familienessen 👨‍👩‍👧‍👦👨‍👩‍👧‍👦👨‍👩‍👧",
            "Pizza 🇮🇹🇮🇹🇮🇹🇮🇹",
            "Käsespätzle mit Röstzwiebeln und grünem Salat"})
    void ellipsizeCutsOnlyBetweenGraphemes(String original) {
        // what is drawn: emoji the bundled font lacks are dropped first (no tofu boxes)
        String text = TextPainter.displayable(original, METRICS.getFont());
        for (int width = 0; width <= METRICS.stringWidth(text) + 5; width += 3) {
            String shown = GraphemeText.ellipsize(text, METRICS, width);
            assertThat(METRICS.stringWidth(shown)).as("width %d", width).isLessThanOrEqualTo(Math.max(width, 0));
            assertThat(endsOnBoundary(text, shown)).as("'%s' at width %d", shown, width).isTrue();
        }
        assertThat(GraphemeText.ellipsize(text, METRICS, 100_000)).isEqualTo(text);
    }

    @Test
    void wrapBreaksAtSpacesAndEllipsizesTheLastAllowedLine() {
        String text = "Selbstgemachte Käsespätzle mit Röstzwiebeln, grünem Salat und Gurken-Dill-Joghurt für alle";
        int width = METRICS.stringWidth("Selbstgemachte Käsespätzle") + 2;

        List<String> all = GraphemeText.wrap(text, METRICS, width, 100);
        assertThat(String.join(" ", all)).isEqualTo(text);
        assertThat(all).allSatisfy(line -> assertThat(METRICS.stringWidth(line)).isLessThanOrEqualTo(width));
        assertThat(all.get(0)).isEqualTo("Selbstgemachte Käsespätzle");

        List<String> two = GraphemeText.wrap(text, METRICS, width, 2);
        assertThat(two).hasSize(2);
        assertThat(two.get(0)).isEqualTo(all.get(0));
        assertThat(two.get(1)).endsWith(GraphemeText.ELLIPSIS);
        assertThat(METRICS.stringWidth(two.get(1))).isLessThanOrEqualTo(width);
    }

    @Test
    void aWordLongerThanALineIsBrokenBetweenGraphemes() {
        String word = "Donaudampfschifffahrtsgesellscháftskäpitänsmütze";
        int width = METRICS.stringWidth("Donaudampf");

        List<String> lines = GraphemeText.wrap(word, METRICS, width, 100);

        assertThat(String.join("", lines)).isEqualTo(word);
        assertThat(lines).hasSizeGreaterThan(2);
        StringBuilder prefix = new StringBuilder();
        for (String line : lines) {
            prefix.append(line);
            assertThat(endsOnBoundary(word, prefix.toString())).as(prefix.toString()).isTrue();
            assertThat(METRICS.stringWidth(line)).isLessThanOrEqualTo(width);
        }
    }

    @Test
    void emojiTheBundledFontLacksAreNeverDrawnAsTofu() {
        assertThat(METRICS.getFont().canDisplay(0x1F35D)).isFalse();
        assertThat(GraphemeText.ellipsize("🍝 Spaghetti", METRICS, 100_000)).isEqualTo("Spaghetti");
        assertThat(GraphemeText.ellipsize("Pizza 🍕 mit Salat", METRICS, 100_000)).isEqualTo("Pizza mit Salat");
        // M8 adversary r1: a symbol with a vector fallback stays (drawn by TextPainter.drawString), other emoji go
        assertThat(GraphemeText.wrap("❤️ Geburtstagskuchen 🎂", METRICS, 100_000, 2))
                .containsExactly("❤ Geburtstagskuchen");
        assertThat(GraphemeText.wrap("🎂", METRICS, 100_000, 2)).containsExactly(TextPainter.MISSING_GLYPH);
        assertThat(GraphemeText.ellipsize("Käsespätzle", METRICS, 100_000)).isEqualTo("Käsespätzle");
    }

    @Test
    void degenerateInputs() {
        assertThat(GraphemeText.wrap(null, METRICS, 100, 3)).isEmpty();
        assertThat(GraphemeText.wrap("x", METRICS, 100, 0)).isEmpty();
        assertThat(GraphemeText.wrap("   ", METRICS, 100, 3)).isEmpty();
        assertThat(GraphemeText.ellipsize("", METRICS, 0)).isEmpty();
        assertThat(GraphemeText.ellipsize(null, METRICS, 10)).isEmpty();
        // narrower than one character: at least one grapheme per line, so the loop always progresses
        assertThat(GraphemeText.wrap("äöü", METRICS, 1, 10)).containsExactly("ä", "ö", "ü");
    }
}
