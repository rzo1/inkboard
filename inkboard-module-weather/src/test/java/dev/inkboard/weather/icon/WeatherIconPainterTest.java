package dev.inkboard.weather.icon;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WeatherIconPainterTest {

    private static final int PAD = 8;
    private static final int[] SIZES = {32, 64, 128};
    private static final int WHITE = 255;

    @BeforeAll
    static void headless() {
        System.setProperty("java.awt.headless", "true");
    }

    @ParameterizedTest(name = "{0} px")
    @ValueSource(ints = {32, 64, 128})
    void nothingIsDrawnOutsideTheBoundsEvenWithoutTheSafetyClip(int size) {
        for (WeatherIcon icon : WeatherIcon.values()) {
            for (BiConsumer<Graphics2D, Rectangle> painter : Map.<String, BiConsumer<Graphics2D, Rectangle>>of(
                    "paint", (g, r) -> WeatherIconPainter.paint(g, r, icon),
                    "unclipped", (g, r) -> WeatherIconPainter.paintUnclipped(g, r, icon)).values()) {
                BufferedImage img = canvas(size, size);
                Graphics2D g = img.createGraphics();
                painter.accept(g, new Rectangle(PAD, PAD, size, size));
                g.dispose();
                assertOnlyInside(img, new Rectangle(PAD, PAD, size, size), icon + " @" + size);
            }
        }
    }

    @Test
    void nonSquareBoundsAreRespectedAndTheIconIsCentred() {
        for (WeatherIcon icon : WeatherIcon.values()) {
            Rectangle wide = new Rectangle(PAD, PAD, 120, 50);
            BufferedImage img = canvas(120, 50);
            Graphics2D g = img.createGraphics();
            WeatherIconPainter.paintUnclipped(g, wide, icon);
            g.dispose();
            // the 50 x 50 square in the middle of the 120 x 50 bounds
            assertOnlyInside(img, new Rectangle(PAD + 35, PAD, 50, 50), icon + " wide");
        }
    }

    @Test
    void neverEmptyAndOutlinesStayBlackAfterQuantization() {
        for (int size : SIZES) {
            for (WeatherIcon icon : WeatherIcon.values()) {
                int[] q = quantized(render(icon, size));
                long inked = IntStream.of(q).filter(v -> v < WHITE).count();
                long black = IntStream.of(q).filter(v -> v <= 34).count();
                assertThat(inked).as("%s @%d inked pixels", icon, size).isGreaterThan(q.length * 8L / 100);
                assertThat(black).as("%s @%d black pixels (outlines)", icon, size).isGreaterThan(q.length * 3L / 100);
            }
        }
    }

    @Test
    void paletteTonesAreExact16LevelGrays() {
        for (Color c : WeatherIconPainter.PALETTE) {
            assertThat(c.getRed()).isEqualTo(c.getGreen()).isEqualTo(c.getBlue());
            assertThat(c.getRed() % 17).as("tone %d is a 16-level gray", c.getRed()).isZero();
        }
    }

    /**
     * Checked on the raw (unquantized) render: every pixel that is neither white nor exactly one of the five
     * palette tones comes from anti-aliasing, and such pixels must stay a bounded share of the ink. A fill or
     * line in a non-palette gray would cover large areas and break the bound. The share grows as the icon
     * shrinks (more edge per area): measured maximum 2026-12-06 about 71 % at 32 px, 50 % at 64 px, 31 % at
     * 128 px.
     */
    @ParameterizedTest(name = "{0} px")
    @ValueSource(ints = {32, 64, 128})
    void rawRenderUsesPaletteTonesExceptForAntiAliasedEdges(int size) {
        double maxShare = switch (size) {
            case 32 -> 0.78;
            case 64 -> 0.56;
            default -> 0.36;
        };
        for (WeatherIcon icon : WeatherIcon.values()) {
            assertThat(offPaletteShare(pixels(render(icon, size))))
                    .as("%s @%d share of ink in non-palette grays", icon, size)
                    .isLessThanOrEqualTo(maxShare);
        }
    }

    @Test
    void everyIconIsDistinctFromEveryOtherAtEverySize() {
        for (int size : SIZES) {
            Map<WeatherIcon, int[]> images = new EnumMap<>(WeatherIcon.class);
            for (WeatherIcon icon : WeatherIcon.values()) {
                images.put(icon, quantized(render(icon, size)));
            }
            for (WeatherIcon a : WeatherIcon.values()) {
                for (WeatherIcon b : WeatherIcon.values()) {
                    if (a.ordinal() < b.ordinal()) {
                        int[] pa = images.get(a);
                        int[] pb = images.get(b);
                        // count pixels that differ by at least two gray levels, ignoring anti-aliasing jitter
                        long diff = IntStream.range(0, pa.length).filter(i -> Math.abs(pa[i] - pb[i]) >= 34).count();
                        assertThat(diff).as("%s vs %s @%d", a, b, size).isGreaterThan(pa.length * 3L / 100);
                    }
                }
            }
        }
    }

    @Test
    void graphicsStateIsLeftUnchanged() {
        BufferedImage img = canvas(64, 64);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        BasicStroke stroke = new BasicStroke(3);
        g.setStroke(stroke);
        g.translate(2, 3);
        AffineTransform transform = g.getTransform();
        Shape clip = new Rectangle(0, 0, 70, 70);
        g.setClip(clip);

        WeatherIconPainter.paint(g, new Rectangle(PAD, PAD, 64, 64), WeatherIcon.THUNDERSTORM);

        assertThat(g.getColor()).isEqualTo(Color.RED);
        assertThat(g.getStroke()).isEqualTo(stroke);
        assertThat(g.getTransform()).isEqualTo(transform);
        assertThat(g.getClip()).isEqualTo(clip);
        g.dispose();
    }

    @Test
    void emptyBoundsPaintNothing() {
        BufferedImage img = canvas(16, 16);
        Graphics2D g = img.createGraphics();
        WeatherIconPainter.paint(g, new Rectangle(PAD, PAD, 0, 16), WeatherIcon.CLEAR_DAY);
        g.dispose();
        assertThat(IntStream.of(pixels(img)).allMatch(v -> v == WHITE)).isTrue();
    }

    /** Writes target/weather-icons-contact-sheet.png: one row per icon, 128/64/32 px, quantized to 16 grays. */
    @Test
    void writesAContactSheet() throws IOException {
        int cell = 128 + 2 * PAD;
        WeatherIcon[] icons = WeatherIcon.values();
        int columns = 4;
        int rows = (icons.length + columns - 1) / columns;
        int blockWidth = cell + (64 + 2 * PAD) + (32 + 2 * PAD);
        BufferedImage sheet = new BufferedImage(columns * blockWidth, rows * cell, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = sheet.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        for (int i = 0; i < icons.length; i++) {
            int x = (i % columns) * blockWidth;
            int y = (i / columns) * cell;
            int offset = 0;
            for (int size : new int[] {128, 64, 32}) {
                WeatherIconPainter.paint(g, new Rectangle(x + offset + PAD, y + PAD, size, size), icons[i]);
                offset += size + 2 * PAD;
            }
            g.setColor(new Color(204, 204, 204));
            g.drawRect(x, y, blockWidth - 1, cell - 1);
        }
        g.dispose();
        // raw sheet (before the quantization for the file): mostly exact palette tones
        assertThat(offPaletteShare(pixels(sheet))).isLessThanOrEqualTo(0.5);
        quantizeInPlace(sheet);

        Path out = Path.of("target", "weather-icons-contact-sheet.png");
        Files.createDirectories(out.getParent());
        assertThat(ImageIO.write(sheet, "png", out.toFile())).isTrue();
        assertThat(out).exists();
    }

    private static BufferedImage render(WeatherIcon icon, int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, size, size);
        WeatherIconPainter.paint(g, new Rectangle(0, 0, size, size), icon);
        g.dispose();
        return img;
    }

    private static BufferedImage canvas(int width, int height) {
        BufferedImage img = new BufferedImage(width + 2 * PAD, height + 2 * PAD, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.dispose();
        return img;
    }

    private static void assertOnlyInside(BufferedImage img, Rectangle inside, String what) {
        Raster r = img.getRaster();
        int inkInside = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int v = r.getSample(x, y, 0);
                if (inside.contains(x, y)) {
                    inkInside += v < WHITE ? 1 : 0;
                } else {
                    assertThat(v).as("%s: pixel (%d,%d) outside %s", what, x, y, inside).isEqualTo(WHITE);
                }
            }
        }
        assertThat(inkInside).as("%s draws something", what).isPositive();
    }

    private static int[] pixels(BufferedImage img) {
        return img.getRaster().getPixels(0, 0, img.getWidth(), img.getHeight(), (int[]) null);
    }

    /** Simple 16-level quantization: nearest multiple of 17. */
    private static int[] quantized(BufferedImage img) {
        return IntStream.of(pixels(img)).map(WeatherIconPainterTest::quantize).toArray();
    }

    private static int quantize(int v) {
        return Math.round(v / 17f) * 17;
    }

    private static void quantizeInPlace(BufferedImage img) {
        int[] q = quantized(img);
        img.getRaster().setPixels(0, 0, img.getWidth(), img.getHeight(), q);
    }

    /** Share of the non-white pixels whose value is not exactly a palette tone. */
    private static double offPaletteShare(int[] raw) {
        long inked = IntStream.of(raw).filter(v -> v < WHITE).count();
        long off = IntStream.of(raw).filter(v -> v < WHITE && !isPaletteTone(v)).count();
        return inked == 0 ? 0 : (double) off / inked;
    }

    private static boolean isPaletteTone(int v) {
        return WeatherIconPainter.PALETTE.stream().anyMatch(c -> c.getRed() == v);
    }
}
