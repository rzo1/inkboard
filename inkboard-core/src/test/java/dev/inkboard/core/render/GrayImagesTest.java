package dev.inkboard.core.render;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.render.GrayPalette;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class GrayImagesTest {

    @Test
    void quantizeLeavesOnlyPaletteValues() {
        BufferedImage image = GrayImages.create(256, 1);
        for (int x = 0; x < 256; x++) {
            image.getRaster().setSample(x, 0, 0, x);
        }

        GrayImages.quantize(image, new GrayPalette(16));

        for (int x = 0; x < 256; x++) {
            assertThat(image.getRaster().getSample(x, 0, 0) % 17).isZero();
        }
    }

    @Test
    void rotationIsLosslessAndClockwise() {
        BufferedImage image = GrayImages.create(3, 2);
        image.getRaster().setSample(0, 0, 0, 10);
        image.getRaster().setSample(2, 1, 0, 200);

        BufferedImage turned = GrayImages.rotate(image, 90);
        assertThat(turned.getWidth()).isEqualTo(2);
        assertThat(turned.getHeight()).isEqualTo(3);
        assertThat(turned.getRaster().getSample(1, 0, 0)).isEqualTo(10);
        assertThat(turned.getRaster().getSample(0, 2, 0)).isEqualTo(200);

        BufferedImage back = GrayImages.rotate(GrayImages.rotate(turned, 90), 180);
        assertThat(back.getRaster().getSample(0, 0, 0)).isEqualTo(10);
        assertThat(back.getRaster().getSample(2, 1, 0)).isEqualTo(200);
        assertThat(GrayImages.rotate(image, 0)).isSameAs(image);
        assertThat(GrayImages.rotate(GrayImages.rotate(image, 270), 90).getRaster().getSample(2, 1, 0)).isEqualTo(200);
    }

    @Test
    void thePngIsEightBitGrayscale() throws Exception {
        BufferedImage image = GrayImages.create(40, 30);
        image.getRaster().setSample(5, 5, 0, 136);

        byte[] png = GrayImages.toPng(image);

        ByteBuffer header = ByteBuffer.wrap(png, 16, 10);
        assertThat(header.getInt()).isEqualTo(40);
        assertThat(header.getInt()).isEqualTo(30);
        assertThat(header.get()).as("bit depth").isEqualTo((byte) 8);
        assertThat(header.get()).as("color type grayscale").isEqualTo((byte) 0);
        BufferedImage read = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(read.getRaster().getSample(5, 5, 0)).isEqualTo(136);
    }
}
