package dev.inkboard.spi.render;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * {@link TextPainter#wrap} with one very long word (a pasted URL or code, a repeated compound): bounded time and a
 * correct result. Before M9's final review every line re-measured and re-split the whole rest of the word for every
 * candidate break (cubic); calendar, TODO and meal plan widgets wrap user text through it, in shrink-to-fit loops.
 */
class TextPainterLongWordTest {

    private static final String COMPOUND = "Donaudampfschifffahrtsgesellschaftskapitaensmuetze";

    private static FontMetrics metrics(float size) {
        Graphics2D g = new BufferedImage(10, 10, BufferedImage.TYPE_BYTE_GRAY).createGraphics();
        TextPainter.applyHints(g);
        return g.getFontMetrics(BundledFonts.get().regular(size));
    }

    private static long millis(Runnable run) {
        long start = System.nanoTime();
        run.run();
        return (System.nanoTime() - start) / 1_000_000;
    }

    private static void assertLines(List<String> lines, String word, FontMetrics metrics, int width) {
        assertThat(lines).allSatisfy(l -> assertThat(TextPainter.width(metrics, l)).isLessThanOrEqualTo(width));
        // nothing lost: the pieces (without added hyphens) give the word back
        StringBuilder joined = new StringBuilder();
        for (String line : lines) {
            joined.append(line);
            if (joined.length() < word.length() + 1 && line.endsWith("-")
                    && word.charAt(joined.length() - 1) != '-') {
                joined.setLength(joined.length() - 1);
            }
        }
        assertThat(joined.toString()).isEqualTo(word);
    }

    @Test
    void aTwoThousandLetterWordWrapsQuicklyWithAndWithoutHyphenation() {
        String word = COMPOUND.repeat(40).substring(0, 2000);
        FontMetrics metrics = metrics(16f);
        for (Hyphenator hyphenator : new Hyphenator[] {null, Hyphenator.german(), Hyphenator.english()}) {
            List<String>[] result = new List[1];
            long time = millis(() -> {
                for (int pass = 0; pass < 10; pass++) { // as a shrink-to-fit loop would
                    result[0] = TextPainter.wrap(word, metrics, 120 + pass * 7, hyphenator);
                }
            });
            assertThat(time).as("10 wraps of a 2000-letter word, ms (%s)", hyphenator).isLessThan(1000);
            assertLines(result[0], word, metrics, 183);
        }
    }

    @Test
    void longWordsOfHyphensSlashesAndShortRunsStayFast() {
        FontMetrics metrics = metrics(14f);
        for (String word : List.of("-".repeat(2000), "ab/".repeat(666), "abc-def".repeat(285),
                "https://example.org/" + "a1b2c3".repeat(330))) {
            List<String>[] result = new List[1];
            long time = millis(() -> result[0] = TextPainter.wrap(word, metrics, 90, Locale.GERMANY));
            assertThat(time).as("wrap of %s..., ms", word.substring(0, 10)).isLessThan(500);
            assertLines(result[0], word, metrics, 90);
        }
    }

    @Test
    void aWordOfAtMost64LettersIsStillHyphenatedByThePatterns() {
        FontMetrics metrics = metrics(16f);
        int width = TextPainter.width(metrics, "Donaudampfschifffahrts-") + 2;
        List<String> lines = TextPainter.wrap(COMPOUND, metrics, width, Hyphenator.german());
        assertThat(lines.getFirst()).isEqualTo("Donaudampfschifffahrts-");
    }

    @Test
    void aLongerWordBreaksBetweenClustersWithoutPatterns() {
        assertThat(Hyphenator.german().points(COMPOUND + COMPOUND)).isEmpty(); // 100 letters: no word
        assertThat(Hyphenator.german().points(COMPOUND)).isNotEmpty();
    }
}
