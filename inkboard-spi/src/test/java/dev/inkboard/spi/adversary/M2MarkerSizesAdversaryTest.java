package dev.inkboard.spi.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.render.PersonMarkers;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.render.TextPainter;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * Adversary M2 round 1 (MINOR, opt-in with {@code -Dinkboard.adversary.minor=true}).
 *
 * <p>{@code PersonMarkersTest} proves the suggested markers distinct only at {@link PersonMarkers#DEFAULT_SIZE}
 * (34 px), but the calendar widgets draw them at 22 px (week columns: {@code min(lineHeight, px(22))}) and
 * 24 px (week rows). The same criterion as the builder's test (5 % of the badge area must differ by at
 * least 3 gray levels) is applied at the sizes the widgets really use. Also writes a contact sheet
 * to {@code target/adversary/markers.png} for the owner to judge on the device.
 */
class M2MarkerSizesAdversaryTest {

    private static final RenderContext CTX = RenderContext.builder(
            new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, ZoneId.of("Europe/Berlin"), null, null)).build();

    private static List<PersonMarker> suggested() {
        List<PersonMarker> markers = new ArrayList<>();
        Optional<PersonMarker> next;
        while ((next = PersonMarker.suggest(markers)).isPresent()) {
            markers.add(next.get());
        }
        return markers;
    }

    private static BufferedImage badge(PersonMarker marker, int size) {
        BufferedImage image = new BufferedImage(size + 4, size + 4, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        TextPainter.applyHints(g);
        PersonMarkers.paint(g, new Person(1, "P", "AB", marker, 0, true), 2, 2, size, CTX);
        g.dispose();
        return image;
    }

    private static int difference(BufferedImage a, BufferedImage b) {
        int count = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                if (Math.abs((a.getRGB(x, y) & 0xff) - (b.getRGB(x, y) & 0xff)) >= 3 * 17 - 1) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    void suggestedMarkersStayDistinctAtTheSizesTheCalendarWidgetsUse() throws Exception {
        List<PersonMarker> markers = suggested();
        List<String> tooSimilar = new ArrayList<>();
        Path dir = Path.of("target", "adversary");
        Files.createDirectories(dir);
        for (int size : new int[] {22, 24}) {
            List<BufferedImage> images = markers.stream().map(marker -> badge(marker, size)).toList();
            BufferedImage sheet = new BufferedImage((size + 8) * images.size(), size + 8, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = sheet.createGraphics();
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
            for (int i = 0; i < images.size(); i++) {
                g.drawImage(images.get(i), i * (size + 8) + 2, 2, null);
            }
            g.dispose();
            ImageIO.write(sheet, "png", new File(dir.toFile(), "markers-" + size + ".png"));
            int area = size * size;
            for (int i = 0; i < images.size(); i++) {
                for (int j = i + 1; j < images.size(); j++) {
                    int diff = difference(images.get(i), images.get(j));
                    if (diff <= area / 20) {
                        tooSimilar.add(size + "px " + markers.get(i) + " vs " + markers.get(j) + ": " + diff
                                + " px <= " + area / 20);
                    }
                }
            }
        }
        assertThat(tooSimilar).as("marker pairs that are not distinct at widget sizes").isEmpty();
    }
}
