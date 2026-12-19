package dev.inkboard.weather.warnings;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

class WarningIconPainterTest {

    @Test
    void everyIconDrawsInsideItsSquareOnly() {
        for (WarningGroup group : WarningGroup.values()) {
            for (int size : new int[] {12, 32, 90}) {
                BufferedImage image = new BufferedImage(size + 40, size + 40, BufferedImage.TYPE_BYTE_GRAY);
                Graphics2D g = image.createGraphics();
                g.setColor(Color.WHITE);
                g.fillRect(0, 0, image.getWidth(), image.getHeight());
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                Rectangle square = new Rectangle(20, 20, size, size);
                WarningIconPainter.paint(g, square, group, Color.BLACK);
                g.dispose();
                int inside = 0;
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        if (image.getRaster().getSample(x, y, 0) < 250) {
                            assertThat(square.contains(x, y)).as(group + " " + size + " at " + x + "," + y).isTrue();
                            inside++;
                        }
                    }
                }
                assertThat(inside).as(group + " draws something").isGreaterThan(size / 2);
            }
        }
    }

    @Test
    void tinySquaresDrawNothing() {
        BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        WarningIconPainter.paint(g, new Rectangle(0, 0, 5, 5), WarningGroup.WIND, Color.WHITE);
        g.dispose();
        assertThat(image.getRaster().getSample(2, 2, 0)).isZero();
    }
}
