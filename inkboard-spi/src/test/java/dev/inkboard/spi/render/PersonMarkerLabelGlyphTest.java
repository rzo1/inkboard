package dev.inkboard.spi.render;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Badge labels go through {@link TextPainter#displayable}: symbols are vector shapes in every marker style. */
class PersonMarkerLabelGlyphTest {

    private static final RenderContext CTX = RenderContext.builder(
            new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, ZoneId.of("Europe/Berlin"), null, null)).build();

    private static int[] badge(String label, PersonMarker.Style style) {
        int size = PersonMarkers.size(CTX);
        BufferedImage image = new BufferedImage(size + 20, size + 20, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        TextPainter.applyHints(g);
        PersonMarkers.paint(g, new Person(1, "P", label, new PersonMarker(6, style), 0, true), 10, 10, size, CTX);
        g.dispose();
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    @Test
    void everyStyleDrawsTheHeartAsASymbolNotAsTheMissingGlyph() {
        for (PersonMarker.Style style : PersonMarker.Style.values()) {
            assertThat(Arrays.equals(badge("♥", style), badge("͸", style))).as(style.name()).isFalse();
            assertThat(Arrays.equals(badge("♥", style), badge("", style))).as(style + " draws something").isFalse();
        }
    }

    @Test
    void anEmojiTheFontLacksIsDroppedAndALabelOfOnlyThatShowsAQuestionMark() {
        assertThat(Arrays.equals(badge("🐱", PersonMarker.Style.SOLID), badge("?", PersonMarker.Style.SOLID)))
                .isTrue();
        assertThat(Arrays.equals(badge("A🐱", PersonMarker.Style.SOLID), badge("A", PersonMarker.Style.SOLID)))
                .isTrue();
    }
}
