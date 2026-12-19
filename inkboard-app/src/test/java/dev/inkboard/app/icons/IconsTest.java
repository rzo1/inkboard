package dev.inkboard.app.icons;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/**
 * The PNG icons of the web app (the "iB" monogram, designed assets since 2026-12-19; earlier versions were drawn by
 * this test with Java2D). Checked here: sizes, and opacity where a platform needs it. The iOS
 * {@code apple-touch-icon} and the maskable icons must be opaque (iOS shows transparent pixels of a touch icon as
 * black; a maskable icon is cut by the launcher and must bleed to the edge). The manifest icons of purpose "any"
 * may have transparent rounded corners.
 */
class IconsTest {

    static final Path WEBAPP = Path.of("src/main/webapp");

    @Test
    void theAppIconsExistInTheirSizes() throws IOException {
        for (String dir : new String[] {"icons", "pwa/icons"}) {
            assertSize(dir + "/apple-touch-icon.png", 180, true);
            assertSize(dir + "/icon-192.png", 192, false);
            assertSize(dir + "/icon-512.png", 512, false);
        }
        assertSize("pwa/icons/icon-maskable-192.png", 192, true);
        assertSize("pwa/icons/icon-maskable-512.png", 512, true);
    }

    private static void assertSize(String file, int size, boolean opaque) throws IOException {
        BufferedImage image;
        try (InputStream in = Files.newInputStream(WEBAPP.resolve(file))) {
            image = ImageIO.read(in);
        }
        assertThat(image).as(file).isNotNull();
        assertThat(image.getWidth()).as(file).isEqualTo(size);
        assertThat(image.getHeight()).as(file).isEqualTo(size);
        if (opaque) {
            assertThat(minAlpha(image)).as(file + ": every pixel opaque").isEqualTo(255);
        }
    }

    private static int minAlpha(BufferedImage image) {
        if (!image.getColorModel().hasAlpha()) {
            return 255;
        }
        int min = 255;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                min = Math.min(min, image.getRGB(x, y) >>> 24);
            }
        }
        return min;
    }
}
