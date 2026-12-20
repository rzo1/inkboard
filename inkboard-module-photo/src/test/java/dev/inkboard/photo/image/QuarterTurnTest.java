package dev.inkboard.photo.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

class QuarterTurnTest {

    /** A 300 x 150 master: white, with a black block in the top right corner (x 225..300, y 0..50). */
    private static byte[] master() {
        BufferedImage image = new BufferedImage(300, 150, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 300, 150);
        g.setColor(Color.BLACK);
        g.fillRect(225, 0, 75, 50);
        g.dispose();
        int[] rgb = image.getRGB(0, 0, 300, 150, null, 0, 300);
        return ImageCodec.writeJpeg(300, 150, rgb, PhotoNormalizer.MASTER_QUALITY);
    }

    private static double mean(BufferedImage image, double x0, double y0, double x1, double y1) {
        int ax = (int) (x0 * image.getWidth());
        int ay = (int) (y0 * image.getHeight());
        int bx = (int) (x1 * image.getWidth());
        int by = (int) (y1 * image.getHeight());
        double sum = 0;
        for (int y = ay; y < by; y++) {
            for (int x = ax; x < bx; x++) {
                int rgb = image.getRGB(x, y);
                sum += ((rgb >> 16 & 0xFF) + (rgb >> 8 & 0xFF) + (rgb & 0xFF)) / 3.0;
            }
        }
        return sum / ((bx - ax) * (by - ay));
    }

    @Test
    void onlyQuarterTurnsAreValid() {
        assertThat(QuarterTurn.valid(90)).isTrue();
        assertThat(QuarterTurn.valid(180)).isTrue();
        assertThat(QuarterTurn.valid(270)).isTrue();
        for (int degrees : new int[] {0, -90, 45, 360, 450}) {
            assertThat(QuarterTurn.valid(degrees)).as(String.valueOf(degrees)).isFalse();
            assertThatThrownBy(() -> QuarterTurn.focal(0.5, 0.5, degrees)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> QuarterTurn.turn(master(), 45)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theFocalPointTurnsWithThePicture() {
        // the block's center (0.875, 0.17) of the landscape picture
        assertThat(QuarterTurn.focal(0.875, 0.17, 90)).containsExactly(new double[] {0.83, 0.875}, within(1e-9));
        assertThat(QuarterTurn.focal(0.875, 0.17, 180)).containsExactly(new double[] {0.125, 0.83}, within(1e-9));
        assertThat(QuarterTurn.focal(0.875, 0.17, 270)).containsExactly(new double[] {0.17, 0.125}, within(1e-9));
        // four quarter turns are the identity; the result stays within 0..1
        double[] p = {0.3, 0.9};
        for (int i = 0; i < 4; i++) {
            p = QuarterTurn.focal(p[0], p[1], 90);
            assertThat(p[0]).isBetween(0.0, 1.0);
            assertThat(p[1]).isBetween(0.0, 1.0);
        }
        assertThat(p).containsExactly(new double[] {0.3, 0.9}, within(1e-9));
    }

    @Test
    void aTurnClockwiseMovesTheTopRightCornerToTheBottomRight() {
        QuarterTurn.Turned turned = QuarterTurn.turn(master(), 90);
        assertThat(turned.width()).isEqualTo(150);
        assertThat(turned.height()).isEqualTo(300);
        BufferedImage picture = ImageCodec.readJpeg(turned.master());
        assertThat(picture.getWidth()).isEqualTo(150);
        assertThat(picture.getHeight()).isEqualTo(300);
        // the block's center lands where QuarterTurn.focal says: (0.83, 0.875)
        assertThat(mean(picture, 0.7, 0.78, 0.95, 0.97)).as("block bottom right").isLessThan(40);
        assertThat(mean(picture, 0.05, 0.05, 0.3, 0.3)).as("top left white").isGreaterThan(215);
        assertThat(mean(picture, 0.7, 0.05, 0.95, 0.3)).as("top right white").isGreaterThan(215);
        // the thumbnail is made from the turned master and has no metadata
        BufferedImage thumb = ImageCodec.readJpeg(turned.thumb());
        assertThat(thumb.getWidth()).isEqualTo(150);
        assertThat(thumb.getHeight()).isEqualTo(300);
        assertThat(Exif.read(turned.master())).isEqualTo(Exif.NONE);
    }

    @Test
    void halfAndThreeQuarterTurns() {
        BufferedImage half = ImageCodec.readJpeg(QuarterTurn.turn(master(), 180).master());
        assertThat(half.getWidth()).isEqualTo(300);
        assertThat(mean(half, 0.03, 0.05, 0.22, 0.28)).as("top left white after 180").isGreaterThan(215);
        assertThat(mean(half, 0.03, 0.72, 0.22, 0.95)).as("block bottom left after 180").isLessThan(40);

        QuarterTurn.Turned left = QuarterTurn.turn(master(), 270);
        assertThat(left.width()).isEqualTo(150);
        assertThat(left.height()).isEqualTo(300);
        BufferedImage picture = ImageCodec.readJpeg(left.master());
        // (0.875, 0.17) -> (0.17, 0.125): top left
        assertThat(mean(picture, 0.05, 0.03, 0.3, 0.22)).as("block top left after 270").isLessThan(40);
    }

    @Test
    void aLargeMasterGetsAThumbnailOfTheThumbnailSize() {
        BufferedImage image = new BufferedImage(1200, 800, BufferedImage.TYPE_INT_RGB);
        int[] rgb = image.getRGB(0, 0, 1200, 800, null, 0, 1200);
        QuarterTurn.Turned turned = QuarterTurn.turn(ImageCodec.writeJpeg(1200, 800, rgb, 0.9f), 90);
        assertThat(turned.width()).isEqualTo(800);
        assertThat(turned.height()).isEqualTo(1200);
        BufferedImage thumb = ImageCodec.readJpeg(turned.thumb());
        assertThat(thumb.getHeight()).isEqualTo(PhotoNormalizer.THUMB_LONG_EDGE);
        assertThat(thumb.getWidth()).isEqualTo(320);
    }
}
