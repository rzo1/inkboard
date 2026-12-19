package dev.inkboard.spi.render;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Person badges: suggested markers are visibly different, drawing stays inside the badge. */
class PersonMarkersTest {

    private static final RenderContext CTX = RenderContext.builder(
            new RenderTarget(1072, 1448, 0, 16, Locale.GERMANY, ZoneId.of("Europe/Berlin"), null, null)).build();

    private static BufferedImage badge(PersonMarker marker, String label) {
        int size = PersonMarkers.size(CTX);
        BufferedImage image = new BufferedImage(size + 20, size + 20, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        TextPainter.applyHints(g);
        PersonMarkers.paint(g, new Person(1, "P", label, marker, 0, true), 10, 10, size, CTX);
        g.dispose();
        return image;
    }

    /** Pixels that differ by at least 3 gray levels (of 16, i.e. 51 of 255). */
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
    void everyPairOfSuggestedMarkersDiffersInManyPixelsEvenWithTheSameLabel() {
        List<PersonMarker> markers = new ArrayList<>();
        Optional<PersonMarker> next;
        while ((next = PersonMarker.suggest(markers)).isPresent()) {
            markers.add(next.get());
        }
        List<BufferedImage> images = markers.stream().map(marker -> badge(marker, "AB")).toList();
        int area = PersonMarkers.size(CTX) * PersonMarkers.size(CTX);
        for (int i = 0; i < images.size(); i++) {
            for (int j = i + 1; j < images.size(); j++) {
                assertThat(difference(images.get(i), images.get(j))).as(markers.get(i) + " vs " + markers.get(j))
                        .isGreaterThan(area / 20); // at least 5 % of the badge, ring/stripe pattern alone
            }
        }
    }

    @Test
    void theBadgeAndTheSharedHouseStayInsideTheirSquare() {
        int size = PersonMarkers.size(CTX);
        BufferedImage image = badge(new PersonMarker(0, PersonMarker.Style.SOLID), "WWW");
        BufferedImage house = new BufferedImage(size + 20, size + 20, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = house.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, house.getWidth(), house.getHeight());
        PersonMarkers.paintShared(g, 10, 10, size, CTX);
        g.dispose();
        for (BufferedImage picture : List.of(image, house)) {
            boolean inked = false;
            for (int y = 0; y < picture.getHeight(); y++) {
                for (int x = 0; x < picture.getWidth(); x++) {
                    boolean inside = x >= 9 && y >= 9 && x <= size + 10 && y <= size + 10;
                    int gray = picture.getRGB(x, y) & 0xff;
                    if (!inside) {
                        assertThat(gray).as("pixel %d,%d", x, y).isEqualTo(255);
                    } else if (gray < 128) {
                        inked = true;
                    }
                }
            }
            assertThat(inked).isTrue();
        }
    }
}
