package dev.inkboard.weather.icon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.inkboard.spi.render.GrayPalette;
import dev.inkboard.spi.render.TextPainter;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.geom.Area;
import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class SunMoonIconsTest {

    private static final GrayPalette PALETTE = new GrayPalette(16);
    private static final int SIZE = 200;

    @Test
    void litAreaIsTheIlluminatedFractionOfTheDisc() {
        double r = 100;
        for (double k : new double[] {0.1, 0.25, 0.5, 0.73, 0.9}) {
            Area lit = new Area(SunMoonIcons.litPart(0, 0, r, k, true));
            assertThat(area(lit) / (Math.PI * r * r)).as("k=%s", k).isCloseTo(k, within(0.01));
        }
        assertThat(new Area(SunMoonIcons.litPart(0, 0, r, 0.001, true)).isEmpty()).isTrue();
        assertThat(area(new Area(SunMoonIcons.litPart(0, 0, r, 0.999, true))) / (Math.PI * r * r))
                .isCloseTo(1, within(0.01));
    }

    @Test
    void waxingCrescentIsLitOnTheRightInTheNorthAndOnTheLeftInTheSouth() {
        BufferedImage north = moon(0.25, true, false);
        // inside the disc: right edge lit (white), left part dark
        assertThat(gray(north, 175, 100)).isEqualTo(255);
        assertThat(gray(north, 40, 100)).isLessThan(128);
        assertThat(gray(north, 100, 100)).as("centre: a crescent does not reach it").isLessThan(128);

        BufferedImage south = moon(0.25, true, true);
        assertThat(gray(south, 25, 100)).isEqualTo(255);
        assertThat(gray(south, 160, 100)).isLessThan(128);
        // the mirror image (up to edge pixels: stroke normalization snaps outlines to the pixel grid)
        int differing = 0;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (Math.abs(gray(north, x, y) - gray(south, SIZE - 1 - x, y)) > 34) {
                    differing++;
                }
            }
        }
        assertThat(differing).isLessThan(SIZE * SIZE / 50);
    }

    @Test
    void waningGibbousIsLitOnTheLeftInTheNorthAndReachesPastTheCentre() {
        BufferedImage moon = moon(0.75, false, false);
        assertThat(gray(moon, 25, 100)).isEqualTo(255);
        assertThat(gray(moon, 100, 100)).as("gibbous: the centre is lit").isEqualTo(255);
        assertThat(gray(moon, 180, 100)).isLessThan(128);
    }

    @Test
    void newAndFullMoon() {
        assertThat(gray(moon(0.0, true, false), 100, 100)).isLessThan(128);
        BufferedImage full = moon(1.0, false, false);
        assertThat(gray(full, 30, 100)).isEqualTo(255);
        assertThat(gray(full, 170, 100)).isEqualTo(255);
    }

    @Test
    void onlyPaletteTonesBesidesAntiAliasing() {
        BufferedImage moon = moon(0.4, true, false);
        Set<Integer> values = new TreeSet<>();
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                values.add(PALETTE.nearest(gray(moon, x, y)));
            }
        }
        assertThat(values).hasSizeLessThanOrEqualTo(16).contains(0, 255, PALETTE.dark().getRed());
    }

    @Test
    void riseAndSetGlyphsDiffer() {
        BufferedImage rise = glyph(true, false);
        BufferedImage set = glyph(false, false);
        BufferedImage moonRise = glyph(true, true);
        assertThat(ink(rise)).isGreaterThan(0.03);
        assertThat(pixels(rise)).isNotEqualTo(pixels(set));
        assertThat(pixels(rise)).isNotEqualTo(pixels(moonRise));
        // tiny squares are skipped instead of drawing garbage
        BufferedImage tiny = canvas(10);
        Graphics2D g = tiny.createGraphics();
        SunMoonIcons.paintRiseSet(g, new Rectangle(0, 0, 3, 3), true, false, PALETTE);
        SunMoonIcons.paintMoon(g, new Rectangle(0, 0, 3, 3), 0.5, true, false, PALETTE);
        g.dispose();
        assertThat(ink(tiny)).isZero();
    }

    private static BufferedImage moon(double fraction, boolean waxing, boolean southern) {
        BufferedImage image = canvas(SIZE);
        Graphics2D g = image.createGraphics();
        TextPainter.applyHints(g);
        SunMoonIcons.paintMoon(g, new Rectangle(0, 0, SIZE, SIZE), fraction, waxing, southern, PALETTE);
        g.dispose();
        return image;
    }

    private static BufferedImage glyph(boolean rising, boolean moon) {
        BufferedImage image = canvas(64);
        Graphics2D g = image.createGraphics();
        TextPainter.applyHints(g);
        SunMoonIcons.paintRiseSet(g, new Rectangle(0, 0, 64, 64), rising, moon, PALETTE);
        g.dispose();
        return image;
    }

    private static BufferedImage canvas(int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        g.setColor(PALETTE.white());
        g.fillRect(0, 0, size, size);
        g.dispose();
        return image;
    }

    private static int gray(BufferedImage image, int x, int y) {
        return image.getRaster().getSample(x, y, 0);
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRaster().getPixels(0, 0, image.getWidth(), image.getHeight(), (int[]) null);
    }

    private static double ink(BufferedImage image) {
        int dark = 0;
        int[] pixels = pixels(image);
        for (int p : pixels) {
            if (p < 250) {
                dark++;
            }
        }
        return dark / (double) pixels.length;
    }

    /** Area of a shape by the shoelace formula over its flattened outline. */
    private static double area(Area shape) {
        double total = 0;
        double[] c = new double[6];
        double startX = 0;
        double startY = 0;
        double lastX = 0;
        double lastY = 0;
        for (PathIterator it = shape.getPathIterator(null, 0.01); !it.isDone(); it.next()) {
            int type = it.currentSegment(c);
            if (type == PathIterator.SEG_MOVETO) {
                startX = lastX = c[0];
                startY = lastY = c[1];
            } else if (type == PathIterator.SEG_LINETO) {
                total += lastX * c[1] - c[0] * lastY;
                lastX = c[0];
                lastY = c[1];
            } else if (type == PathIterator.SEG_CLOSE) {
                total += lastX * startY - startX * lastY;
                lastX = startX;
                lastY = startY;
            }
        }
        return Math.abs(total) / 2;
    }
}
