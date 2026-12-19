package dev.inkboard.photo.convert;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.photo.convert.ConversionOptions.Contrast;
import dev.inkboard.photo.convert.ConversionOptions.Dither;
import dev.inkboard.photo.convert.ConversionOptions.Fit;
import dev.inkboard.spi.render.GrayPalette;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class GrayConverterTest {

    private static final GrayPalette SIXTEEN = new GrayPalette(16);

    /** A color "photo": sky gradient, a red sun, dark ground on the left half bottom. */
    static BufferedImage photo(int w, int h) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setPaint(new GradientPaint(0, 0, new Color(40, 90, 200), 0, h, new Color(250, 220, 160)));
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(230, 40, 20));
        g.fillOval(w * 3 / 4 - h / 10, h / 6, h / 5, h / 5);
        g.setColor(new Color(20, 50, 20));
        g.fillRect(0, h * 2 / 3, w / 2, h / 3);
        g.dispose();
        return image;
    }

    private static Set<Integer> grays(byte[] values) {
        Set<Integer> set = new TreeSet<>();
        for (byte b : values) {
            set.add(b & 0xFF);
        }
        return set;
    }

    private static double mean(byte[] values, int w, Rectangle area) {
        double sum = 0;
        for (int y = area.y; y < area.y + area.height; y++) {
            for (int x = area.x; x < area.x + area.width; x++) {
                sum += values[y * w + x] & 0xFF;
            }
        }
        return sum / (area.width * area.height);
    }

    @Test
    void everyPixelIsOneOfTheSixteenLevels() {
        byte[] gray = GrayConverter.convert(photo(1600, 1200), 500, 400, SIXTEEN, ConversionOptions.DEFAULT);
        assertThat(gray).hasSize(500 * 400);
        Set<Integer> values = grays(gray);
        assertThat(values).hasSizeLessThanOrEqualTo(16).hasSizeGreaterThan(8);
        for (int value : values) {
            assertThat(value % 17).as("value %d is a multiple of 0x11", value).isZero();
        }
    }

    @Test
    void otherGrayLevelCountsAreHonoured() {
        GrayPalette four = new GrayPalette(4);
        for (Dither dither : Dither.values()) {
            byte[] gray = GrayConverter.convert(photo(400, 300), 120, 90, four, ConversionOptions.DEFAULT
                    .withFocal(0.5, 0.5));
            assertThat(grays(gray)).isSubsetOf(0, 85, 170, 255);
            byte[] withDither = GrayConverter.convert(photo(400, 300), 120, 90, four,
                    new ConversionOptions(Fit.FILL, dither, Contrast.MEDIUM, true, 0.5, 0.5));
            assertThat(grays(withDither)).isSubsetOf(0, 85, 170, 255);
        }
    }

    @Test
    void ditheringKeepsTheMeanBrightnessOfAGradient() {
        BufferedImage ramp = new BufferedImage(256, 64, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 256; x++) {
            for (int y = 0; y < 64; y++) {
                ramp.setRGB(x, y, new Color(x, x, x).getRGB());
            }
        }
        ConversionOptions plain = new ConversionOptions(Fit.FILL, Dither.FLOYD_STEINBERG, Contrast.OFF, false, 0.5,
                0.5);
        GrayPalette two = new GrayPalette(2);
        byte[] gray = GrayConverter.convert(ramp, 256, 64, two, plain);
        assertThat(grays(gray)).containsExactly(0, 255);
        // a 25 % and a 75 % band: black and white dots in the right proportion
        assertThat(mean(gray, 256, new Rectangle(54, 0, 20, 64))).isCloseTo(64, org.assertj.core.data.Offset.offset(14.0));
        assertThat(mean(gray, 256, new Rectangle(182, 0, 20, 64))).isCloseTo(192, org.assertj.core.data.Offset.offset(14.0));

        byte[] atkinson = GrayConverter.convert(ramp, 256, 64, SIXTEEN, new ConversionOptions(Fit.FILL,
                Dither.ATKINSON, Contrast.OFF, false, 0.5, 0.5));
        assertThat(mean(atkinson, 256, new Rectangle(118, 0, 20, 64))).isCloseTo(128, org.assertj.core.data.Offset.offset(8.0));
    }

    @Test
    void withoutDitheringEachPixelIsTheNearestLevel() {
        BufferedImage flat = new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = flat.createGraphics();
        g.setColor(new Color(100, 100, 100));
        g.fillRect(0, 0, 20, 20);
        g.dispose();
        byte[] gray = GrayConverter.convert(flat, 10, 10, SIXTEEN,
                new ConversionOptions(Fit.FILL, Dither.OFF, Contrast.OFF, false, 0.5, 0.5));
        // sRGB 100 stays display value 100 (luminance of a gray is the gray): nearest level 102 (0x66)
        assertThat(grays(gray)).containsExactly(102);
    }

    @Test
    void fillCropsAroundTheFocalPoint() {
        // left half black, right half white; a tall narrow area shows only a slice
        BufferedImage halves = new BufferedImage(1000, 500, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = halves.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 1000, 500);
        g.setColor(Color.BLACK);
        g.fillRect(0, 0, 500, 500);
        g.dispose();
        ConversionOptions options = new ConversionOptions(Fit.FILL, Dither.FLOYD_STEINBERG, Contrast.OFF, false, 0,
                0.5);
        byte[] left = GrayConverter.convert(halves, 100, 200, SIXTEEN, options);
        byte[] right = GrayConverter.convert(halves, 100, 200, SIXTEEN, options.withFocal(1, 0.5));
        byte[] center = GrayConverter.convert(halves, 100, 200, SIXTEEN, options.withFocal(0.5, 0.5));
        assertThat(mean(left, 100, new Rectangle(0, 0, 100, 200))).isLessThan(5);
        assertThat(mean(right, 100, new Rectangle(0, 0, 100, 200))).isGreaterThan(250);
        assertThat(mean(center, 100, new Rectangle(0, 0, 45, 200))).isLessThan(10);
        assertThat(mean(center, 100, new Rectangle(55, 0, 45, 200))).isGreaterThan(245);
        assertThat(GrayConverter.crop(1000, 500, 100, 200, 0.5, 0.5)).isEqualTo(new Rectangle(375, 0, 250, 500));
        assertThat(GrayConverter.crop(1000, 500, 100, 200, 0.9, 0.5)).isEqualTo(new Rectangle(750, 0, 250, 500));
    }

    @Test
    void fitShowsTheWholePhotoWithWhiteBars() {
        BufferedImage black = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB); // all black
        byte[] gray = GrayConverter.convert(black, 200, 200, SIXTEEN,
                new ConversionOptions(Fit.FIT, Dither.FLOYD_STEINBERG, Contrast.MEDIUM, true, 0.5, 0.5));
        assertThat(GrayConverter.fitted(400, 200, 200, 200)).isEqualTo(new Rectangle(0, 50, 200, 100));
        assertThat(mean(gray, 200, new Rectangle(0, 0, 200, 50))).isEqualTo(255);
        assertThat(mean(gray, 200, new Rectangle(0, 150, 200, 50))).isEqualTo(255);
        assertThat(mean(gray, 200, new Rectangle(0, 52, 200, 96))).isLessThan(5);
    }

    @Test
    void theConversionIsDeterministic() {
        BufferedImage source = photo(1200, 900);
        for (Dither dither : Dither.values()) {
            ConversionOptions options = new ConversionOptions(Fit.FILL, dither, Contrast.HIGH, true, 0.3, 0.7);
            assertThat(GrayConverter.convert(source, 333, 222, SIXTEEN, options))
                    .isEqualTo(GrayConverter.convert(photo(1200, 900), 333, 222, SIXTEEN, options));
        }
    }

    @Test
    void autoLevelsStretchAWashedOutPhoto() {
        // a low-contrast picture between 110 and 150
        BufferedImage dull = new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 200; x++) {
            int v = 110 + x * 40 / 200;
            for (int y = 0; y < 100; y++) {
                dull.setRGB(x, y, new Color(v, v, v).getRGB());
            }
        }
        ConversionOptions off = new ConversionOptions(Fit.FILL, Dither.OFF, Contrast.OFF, false, 0.5, 0.5);
        ConversionOptions medium = new ConversionOptions(Fit.FILL, Dither.OFF, Contrast.MEDIUM, false, 0.5, 0.5);
        Set<Integer> flat = grays(GrayConverter.convert(dull, 200, 100, SIXTEEN, off));
        Set<Integer> stretched = grays(GrayConverter.convert(dull, 200, 100, SIXTEEN, medium));
        assertThat(flat.size()).isLessThanOrEqualTo(4);
        assertThat(stretched.size()).isGreaterThanOrEqualTo(12);
        assertThat(stretched).contains(0, 255);
    }
}
