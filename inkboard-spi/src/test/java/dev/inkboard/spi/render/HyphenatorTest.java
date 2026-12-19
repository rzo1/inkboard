package dev.inkboard.spi.render;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Liang hyphenation with the shipped TeX patterns, and the hyphenating wrap built on it (M9 D). */
class HyphenatorTest {

    private static String hyphenated(Hyphenator hyphenator, String word) {
        int[] points = hyphenator.points(word);
        StringBuilder out = new StringBuilder(word);
        for (int i = points.length - 1; i >= 0; i--) {
            out.insert(points[i], '-');
        }
        return out.toString();
    }

    @Test
    void germanPatternsFindSyllablesAndCompoundJoints() {
        Hyphenator de = Hyphenator.german();
        assertThat(hyphenated(de, "Jahreshauptversammlung")).isEqualTo("Jah-res-haupt-ver-samm-lung");
        assertThat(hyphenated(de, "Weihnachtsmarkt")).isEqualTo("Weih-nachts-markt");
        assertThat(hyphenated(de, "Weihnachtsfeier")).isEqualTo("Weih-nachts-feier");
        assertThat(hyphenated(de, "Heizungsableser")).isEqualTo("Hei-zungs-ab-le-ser");
        assertThat(hyphenated(de, "Steuererklärung")).isEqualTo("Steu-er-erklä-rung");
        assertThat(hyphenated(de, "Überweisung")).isEqualTo("Über-wei-sung");
    }

    @Test
    void englishPatternsAndTheirExceptions() {
        Hyphenator en = Hyphenator.english();
        assertThat(hyphenated(en, "appointment")).isEqualTo("ap-point-ment");
        assertThat(hyphenated(en, "university")).isEqualTo("uni-ver-sity"); // from the exception list
        assertThat(Hyphenator.forLocale(Locale.UK)).isSameAs(en);
        assertThat(Hyphenator.forLocale(Locale.GERMANY)).isSameAs(Hyphenator.german());
        assertThat(Hyphenator.forLocale(null)).isSameAs(Hyphenator.german());
    }

    @Test
    void neverFewerThanTwoLettersBeforeAndThreeAfterAPoint() {
        for (Hyphenator hyphenator : List.of(Hyphenator.german(), Hyphenator.english())) {
            for (String word : List.of("Jahreshauptversammlung", "Weihnachtsfeier", "Abenteuer", "Oase", "Uhu",
                    "Ableser", "eine", "Christmas", "dentist", "über")) {
                for (int point : hyphenator.points(word)) {
                    assertThat(point).as(word).isGreaterThanOrEqualTo(Hyphenator.LEFT_MIN);
                    assertThat(word.length() - point).as(word).isGreaterThanOrEqualTo(Hyphenator.RIGHT_MIN);
                }
            }
        }
        assertThat(Hyphenator.german().points("Oase")).isEmpty();
    }

    @Test
    void onlyRunsOfLettersAreHyphenatedAndOffsetsPointIntoTheWholeWord() {
        Hyphenator de = Hyphenator.german();
        assertThat(hyphenated(de, "(Weihnachtsmarkt),")).isEqualTo("(Weih-nachts-markt),");
        assertThat(hyphenated(de, "Mathe-Hausaufgaben")).isEqualTo("Ma-the-Haus-auf-ga-ben");
        assertThat(de.points("12345678")).isEmpty();
        assertThat(de.points("")).isEmpty();
        // capitals are hyphenated like small letters
        assertThat(hyphenated(de, "WEIHNACHTSMARKT")).isEqualTo("WEIH-NACHTS-MARKT");
    }

    @Test
    void theWrapBreaksALongWordAtAPatternPointNeverMidSyllable() {
        BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        try {
            Font font = BundledFonts.get().regular(28f);
            FontMetrics metrics = g.getFontMetrics(font);
            // the column of the gallery finding: "Ja-" / "hreshauptversamm..."
            int width = metrics.stringWidth("Elternabend und Ja-") + 2;
            List<String> lines = TextPainter.wrap("Elternabend und Jahreshauptversammlung", metrics, width,
                    Locale.GERMANY);
            assertThat(lines).allSatisfy(line -> assertThat(metrics.stringWidth(line)).isLessThanOrEqualTo(width));
            assertThat(String.join("|", lines)).doesNotContain("Ja-|").doesNotContain("Jahreshauptversamm-|");
            // the word starts on the second line and only breaks at pattern points ("Jahreshaupt-", "versamm-" ...)
            assertThat(lines.getFirst()).isEqualTo("Elternabend und");
            assertThat(String.join("", lines.subList(1, lines.size())).replace("-", ""))
                    .isEqualTo("Jahreshauptversammlung");
            for (String line : lines.subList(1, lines.size() - 1)) {
                String head = line.substring(0, line.length() - 1);
                assertThat(line).endsWith("-");
                assertThat(List.of("Jah", "Jahres", "Jahreshaupt", "Jahreshauptver", "Jahreshauptversamm", "res",
                        "resha", "haupt", "hauptver", "hauptversamm", "ver", "versamm", "samm"))
                        .as(line).anyMatch(head::endsWith);
            }

            int narrow = metrics.stringWidth("Weihnachtsm-") + 1;
            assertThat(TextPainter.wrap("Weihnachtsmarkt", metrics, narrow, Locale.GERMANY))
                    .containsExactly("Weihnachts-", "markt");
            int feier = metrics.stringWidth("Weihnachtsfei-") + 1;
            assertThat(TextPainter.wrap("Weihnachtsfeier", metrics, feier, Locale.GERMANY))
                    .containsExactly("Weihnachts-", "feier");
            int ableser = metrics.stringWidth("Heizungsab-") + 2;
            assertThat(TextPainter.wrap("Heizungsableser", metrics, ableser, Locale.GERMANY))
                    .containsExactly("Heizungsab-", "leser");
        } finally {
            g.dispose();
        }
    }

    @Test
    void anEllipsisNeverFollowsPunctuation() {
        assertThat(TextPainter.withEllipsis("vergessen.")).isEqualTo("vergessen…");
        assertThat(TextPainter.withEllipsis("Weihnachts-")).isEqualTo("Weihnachts…");
        assertThat(TextPainter.withEllipsis("Brot, ")).isEqualTo("Brot…");
        assertThat(TextPainter.withEllipsis("schon…")).isEqualTo("schon…");
        assertThat(TextPainter.withEllipsis("(Brüche)")).isEqualTo("(Brüche)…");

        BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        try {
            FontMetrics metrics = g.getFontMetrics(BundledFonts.get().regular(24f));
            assertThat(TextPainter.truncated("Nicht vergessen.", metrics, 1000)).isEqualTo("Nicht vergessen…");
            String cut = TextPainter.ellipsize("Nicht vergessen. Morgen kommt", metrics,
                    metrics.stringWidth("Nicht vergessen.…") + 1);
            assertThat(cut).isEqualTo("Nicht vergessen…");
        } finally {
            g.dispose();
        }
    }
}
