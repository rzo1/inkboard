package dev.inkboard.app.icons;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * The PNG icons of the web app (iOS {@code apple-touch-icon} 180x180, manifest 192 and 512) are drawn
 * here with Java2D from the same shapes as {@code icons/icon.svg} and committed. Regenerate with
 * {@code mvn -pl inkboard-app test -Dtest=IconsTest -Dinkboard.icons.write=true}; normally the test
 * only checks the committed files.
 */
class IconsTest {

    static final Path ICONS = Path.of("src/main/webapp/icons");
    static final int[] SIZES = {180, 192, 512};

    @Test
    void thePngIconsExistInTheirSizes() throws IOException {
        if (Boolean.getBoolean("inkboard.icons.write")) {
            for (int size : SIZES) {
                ImageIO.write(draw(size), "png", ICONS.resolve(name(size)).toFile());
            }
        }
        for (int size : SIZES) {
            BufferedImage image = ImageIO.read(Files.newInputStream(ICONS.resolve(name(size))));
            assertThat(image.getWidth()).as(name(size)).isEqualTo(size);
            assertThat(image.getHeight()).as(name(size)).isEqualTo(size);
            // opaque: iOS shows transparent touch icons on black
            assertThat(image.getColorModel().hasAlpha()).as(name(size)).isFalse();
        }
    }

    static String name(int size) {
        return size == 180 ? "apple-touch-icon.png" : "icon-" + size + ".png";
    }

    /** icon.svg on a 64 unit grid, scaled; full-bleed background (iOS rounds the corners itself). */
    static BufferedImage draw(int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            double u = size / 64.0;
            g.setColor(new Color(0x22, 0x22, 0x22));
            g.fillRect(0, 0, size, size);
            g.setColor(new Color(0xee, 0xee, 0xee));
            g.fill(new RoundRectangle2D.Double(14 * u, 10 * u, 36 * u, 44 * u, 8 * u, 8 * u));
            g.setColor(new Color(0x44, 0x44, 0x44));
            g.fill(new java.awt.geom.Rectangle2D.Double(19 * u, 16 * u, 26 * u, 6 * u));
            g.setColor(new Color(0x77, 0x77, 0x77));
            g.fill(new java.awt.geom.Rectangle2D.Double(19 * u, 26 * u, 18 * u, 3 * u));
            g.fill(new java.awt.geom.Rectangle2D.Double(19 * u, 32 * u, 22 * u, 3 * u));
            g.fill(new java.awt.geom.Rectangle2D.Double(19 * u, 38 * u, 14 * u, 3 * u));
        } finally {
            g.dispose();
        }
        return image;
    }
}
