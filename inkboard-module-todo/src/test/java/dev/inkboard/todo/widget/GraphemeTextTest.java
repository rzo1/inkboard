package dev.inkboard.todo.widget;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.render.BundledFonts;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;
import org.junit.jupiter.api.Test;

class GraphemeTextTest {

    private static FontMetrics metrics() {
        Graphics2D g = new BufferedImage(10, 10, BufferedImage.TYPE_BYTE_GRAY).createGraphics();
        return g.getFontMetrics(BundledFonts.get().regular(30));
    }

    @Test
    void shortTextIsUnchanged() {
        assertThat(GraphemeText.ellipsize("Müll", metrics(), 500)).isEqualTo("Müll");
        assertThat(GraphemeText.wrap("Müll rausbringen", metrics(), 500, 2)).containsExactly("Müll rausbringen");
    }

    @Test
    void shorteningNeverSplitsAUserPerceivedCharacter() {
        FontMetrics metrics = metrics();
        String family = "👨‍👩‍👧";
        String flag = "🇩🇪";
        String decomposed = "é";
        // what is drawn: emoji the bundled font lacks are dropped first (no tofu boxes)
        String text = dev.inkboard.spi.render.TextPainter.displayable((family + flag + decomposed).repeat(20),
                metrics.getFont());
        for (int width = 10; width < 400; width += 7) {
            String shortened = GraphemeText.ellipsize(text, metrics, width);
            assertThat(metrics.stringWidth(shortened)).isLessThanOrEqualTo(Math.max(width, metrics.stringWidth("…")));
            String body = shortened.endsWith("…") ? shortened.substring(0, shortened.length() - 1) : shortened;
            assertThat(text).startsWith(body);
            List<String> clusters = GraphemeText.clusters(body);
            assertThat(String.join("", clusters)).isEqualTo(body);
            assertThat(GraphemeText.clusters(text).subList(0, clusters.size())).isEqualTo(clusters);
        }
    }

    @Test
    void symbolsTheBundledFontLacksAreNeverDrawnAsTofu() {
        FontMetrics metrics = metrics();
        assertThat(metrics.getFont().canDisplay(0x2713)).isFalse();
        // M8 adversary r1: ✓ has a vector fallback (drawn by TextPainter.drawString) and stays; other emoji go
        assertThat(GraphemeText.wrap("✓ Müll raus", metrics, 500, 2)).containsExactly("✓ Müll raus");
        assertThat(GraphemeText.ellipsize("Wäsche 👕👖", metrics, 500)).isEqualTo("Wäsche");
    }

    @Test
    void wrappingLimitsTheLinesAndEndsWithAnEllipsis() {
        FontMetrics metrics = metrics();
        String title = "Überweisung für die Klassenfahrt nach Füssen inklusive Busfahrt prüfen und abschicken";
        List<String> lines = GraphemeText.wrap(title, metrics, 300, 2);
        assertThat(lines).hasSize(2);
        assertThat(lines.getLast()).endsWith("…");
        assertThat(lines).allSatisfy(line -> assertThat(metrics.stringWidth(line)).isLessThanOrEqualTo(300));
        assertThat(lines.getFirst()).startsWith("Überweisung");
    }

    @Test
    void anOverlongWordIsBrokenBetweenClustersWithAHyphen() {
        FontMetrics metrics = metrics();
        String word = dev.inkboard.spi.render.TextPainter.displayable("Donaudampfschifffahrtsgesellschaftskapitän🇩🇪🇩🇪🇩🇪",
                metrics.getFont());
        List<String> lines = GraphemeText.wrap(word, metrics, 120, 10);
        assertThat(lines).hasSizeGreaterThan(1);
        assertThat(lines).allSatisfy(line -> assertThat(metrics.stringWidth(line)).isLessThanOrEqualTo(120));
        // every line but the last ends with the added hyphen (the word has none of its own) or a flag
        StringBuilder joined = new StringBuilder();
        List<String> wordClusters = GraphemeText.clusters(word);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (i < lines.size() - 1 && line.endsWith("-")) {
                line = line.substring(0, line.length() - 1);
            }
            joined.append(line);
            // each break lies on a cluster boundary: the joined prefix is a whole number of clusters
            assertThat(GraphemeText.clusters(joined.toString()))
                    .isEqualTo(wordClusters.subList(0, GraphemeText.clusters(joined.toString()).size()));
        }
        assertThat(joined.toString()).isEqualTo(word);
        assertThat(lines.getFirst()).endsWith("-");
    }

    @Test
    void longGermanWordsAreHyphenatedNotCutBare() {
        FontMetrics metrics = metrics();
        int width = metrics.stringWidth("Steuererklärun");
        List<String> lines = GraphemeText.wrap("Steuererklärung abgeben", metrics, width, 3);
        assertThat(lines.getFirst()).endsWith("-");
        assertThat(lines).noneMatch(line -> line.equals("g") || line.startsWith("g "));
        assertThat(String.join("", lines).replace("-", "").replace(" ", ""))
                .isEqualTo("Steuererklärungabgeben");
    }

    @Test
    void aCutLastLineEndsWithAnEllipsisNotAHyphen() {
        FontMetrics metrics = metrics();
        int width = metrics.stringWidth("Steuererklä");
        List<String> lines = GraphemeText.wrap("Steuererklärungsunterlagen sortieren", metrics, width, 2);
        assertThat(lines).hasSize(2);
        assertThat(lines.getLast()).endsWith("…").doesNotEndWith("-…");
        assertThat(lines).allSatisfy(line -> assertThat(metrics.stringWidth(line)).isLessThanOrEqualTo(width));
    }
}
