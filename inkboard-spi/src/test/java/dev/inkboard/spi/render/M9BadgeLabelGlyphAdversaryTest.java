package dev.inkboard.spi.render;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.time.ZoneId;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * ADVERSARY M9 [MINOR]: the person short label is drawn with a plain {@code drawString}
 * ({@code PersonMarkers.draw}), not through {@code TextPainter.displayable}/{@code Symbol} as every other user
 * text since M8. The core accepts any symbol as a short label ({@code PersonText.problem}: OTHER_SYMBOL counts as
 * visible), so a phone-typed "♥" or "🐱" label becomes the font's missing-glyph box in every badge on the Kindle.
 *
 * <p>Evidence: the badge with "♥" is pixel-identical to one whose label is an unassigned code point (U+0378),
 * i.e. both draw the .notdef box. Expected: the vector heart ({@code Symbol}), or the label is rejected.
 */
class M9BadgeLabelGlyphAdversaryTest {

    private static final RenderContext CTX = RenderContext.builder(
            new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, ZoneId.of("Europe/Berlin"), null, null)).build();

    private static BufferedImage badge(String label) {
        int size = PersonMarkers.size(CTX);
        BufferedImage image = new BufferedImage(size + 20, size + 20, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        TextPainter.applyHints(g);
        PersonMarkers.paint(g, new Person(1, "P", label, new PersonMarker(0, PersonMarker.Style.OUTLINE), 0, true),
                10, 10, size, CTX);
        g.dispose();
        return image;
    }

    private static boolean same(BufferedImage a, BufferedImage b) {
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                if (a.getRGB(x, y) != b.getRGB(x, y)) {
                    return false;
                }
            }
        }
        return true;
    }

    @Test
    void aHeartLabelIsNotTheMissingGlyphBox() {
        assertThat(CTX.fonts().bold(20f).canDisplay('♥')).as("precondition: the bundled font has no heart").isFalse();
        assertThat(same(badge("♥"), badge("͸"))).as("badge '♥' equals the badge of a missing glyph").isFalse();
    }
}
