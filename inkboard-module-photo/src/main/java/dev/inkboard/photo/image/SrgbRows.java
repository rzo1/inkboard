package dev.inkboard.photo.image;

import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ColorConvertOp;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.Raster;

/**
 * Rows of any decoded picture as opaque sRGB pixels {@code 0xRRGGBB}, converted in strips so a large picture is
 * never copied as a whole:
 * <ul>
 *   <li>gray pictures (one channel, optionally with alpha): the sample is taken as an sRGB gray value, as browsers
 *       show it (no gamma conversion of Java's linear gray color space);</li>
 *   <li>sRGB pictures: as they are;</li>
 *   <li>any other color space (an embedded ICC profile, for example Display P3 from an iPhone, or CMYK): converted
 *       to sRGB with the JDK's color management ({@link ColorConvertOp}), strip by strip;</li>
 *   <li>transparency is composited onto white (the display's paper color).</li>
 * </ul>
 */
public final class SrgbRows {

    private static final int STRIP = 64;

    private final BufferedImage image;
    private final int width;
    private final int height;
    private final boolean gray;
    private final boolean srgb;
    private final boolean alpha;
    private int stripStart = -1;
    private int[] strip;

    public SrgbRows(BufferedImage image) {
        this.image = image;
        this.width = image.getWidth();
        this.height = image.getHeight();
        ColorSpace space = image.getColorModel().getColorSpace();
        this.gray = space.getType() == ColorSpace.TYPE_GRAY && image.getRaster().getNumBands() <= 2;
        this.srgb = space.isCS_sRGB();
        this.alpha = image.getColorModel().hasAlpha();
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** Copies row {@code y} as {@code 0xRRGGBB} into {@code out[0, width)}. Rows are read best in ascending order. */
    public void row(int y, int[] out) {
        if (y < stripStart || y >= stripStart + STRIP || strip == null) {
            load(y - Math.floorMod(y, STRIP));
        }
        System.arraycopy(strip, (y - stripStart) * width, out, 0, width);
    }

    private void load(int start) {
        int rows = Math.min(STRIP, height - start);
        if (strip == null) {
            strip = new int[Math.min(STRIP, height) * width];
        }
        if (gray) {
            loadGray(start, rows);
        } else if (srgb) {
            image.getRGB(0, start, width, rows, strip, 0, width);
            flatten(rows);
        } else {
            BufferedImage part = image.getSubimage(0, start, width, rows);
            BufferedImage converted = new BufferedImage(width, rows,
                    alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
            new ColorConvertOp(null).filter(part, converted);
            converted.getRGB(0, 0, width, rows, strip, 0, width);
            flatten(rows);
        }
        stripStart = start;
    }

    private void loadGray(int start, int rows) {
        Raster raster = image.getRaster();
        int bands = raster.getNumBands();
        int bits = image.getColorModel() instanceof ComponentColorModel model ? model.getComponentSize(0)
                : DataBuffer.getDataTypeSize(raster.getDataBuffer().getDataType());
        double max = (1L << Math.min(bits, 16)) - 1;
        int[] samples = new int[width];
        int[] alphas = bands > 1 ? new int[width] : null;
        int alphaBits = bands > 1 && image.getColorModel() instanceof ComponentColorModel model
                ? model.getComponentSize(1) : bits;
        double alphaMax = (1L << Math.min(alphaBits, 16)) - 1;
        for (int r = 0; r < rows; r++) {
            raster.getSamples(0, start + r, width, 1, 0, samples);
            if (alphas != null) {
                raster.getSamples(0, start + r, width, 1, 1, alphas);
            }
            for (int x = 0; x < width; x++) {
                int v = (int) Math.round(Math.max(0, Math.min(max, samples[x])) * 255.0 / max);
                if (alphas != null) {
                    double a = Math.max(0, Math.min(alphaMax, alphas[x])) / alphaMax;
                    v = (int) Math.round(v * a + 255 * (1 - a));
                }
                strip[r * width + x] = (v << 16) | (v << 8) | v;
            }
        }
    }

    /** Composites ARGB onto white; drops alpha. */
    private void flatten(int rows) {
        int n = rows * width;
        for (int i = 0; i < n; i++) {
            int argb = strip[i];
            int a = argb >>> 24;
            if (!alpha || a == 255) {
                strip[i] = argb & 0xFFFFFF;
            } else {
                int r = (argb >> 16) & 0xFF;
                int g = (argb >> 8) & 0xFF;
                int b = argb & 0xFF;
                r = (r * a + 255 * (255 - a) + 127) / 255;
                g = (g * a + 255 * (255 - a) + 127) / 255;
                b = (b * a + 255 * (255 - a) + 127) / 255;
                strip[i] = (r << 16) | (g << 8) | b;
            }
        }
    }
}
