package dev.inkboard.photo.convert;

import dev.inkboard.photo.image.Resampler;
import dev.inkboard.photo.image.Srgb;
import dev.inkboard.photo.image.SrgbRows;
import dev.inkboard.spi.render.GrayPalette;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Arrays;

/**
 * Converts a color master into a gray picture of exactly the widget's pixel size whose every pixel is one of the
 * target's gray levels (for 16 levels: 0x00, 0x11, ..., 0xFF), so the render pipeline's own quantization
 * ({@code GrayImages.quantize}, nearest level) leaves it untouched and nothing posterizes. Steps:
 * <ol>
 *   <li>layout: {@code fill} crops the master to the area's aspect ratio around the focal point, {@code fit} scales
 *       the whole master into the area (white bars);</li>
 *   <li>luminance: sRGB decoded to linear light, Rec. 709 weights, area-average downscaling in linear light
 *       ({@link Resampler}), then encoded back to display values (sRGB curve);</li>
 *   <li>tone: auto-levels with percentile clipping, a mild gamma lift (e-ink shows mid-tones darker than a screen)
 *       and an S-curve, both by contrast strength;</li>
 *   <li>unsharp mask (radius about 1 px) against the softness of downscaling and of the panel;</li>
 *   <li>error diffusion (Floyd–Steinberg or Atkinson, serpentine) to the palette, or nearest level without it.</li>
 * </ol>
 * Pure and deterministic: the same master, size, palette and options give the same bytes.
 */
public final class GrayConverter {

    /** Gamma lift of the mid-tones (exponent below 1 brightens). */
    static final double GAMMA = 0.92;
    /** Unsharp mask strength. */
    static final float SHARPEN_AMOUNT = 0.6f;

    private GrayConverter() {
    }

    /**
     * @return {@code width * height} gray values, row by row, each one of {@code palette}'s levels
     */
    public static byte[] convert(BufferedImage master, int width, int height, GrayPalette palette,
            ConversionOptions options) {
        if (width < 1 || height < 1) {
            throw new IllegalArgumentException("Invalid size " + width + "x" + height);
        }
        SrgbRows rows = new SrgbRows(master);
        int mw = rows.width();
        int mh = rows.height();
        byte[] out = new byte[width * height];
        Arrays.fill(out, (byte) palette.value(palette.levels() - 1));
        Rectangle source;
        Rectangle target;
        if (options.fit() == ConversionOptions.Fit.FILL) {
            source = crop(mw, mh, width, height, options.focalX(), options.focalY());
            target = new Rectangle(0, 0, width, height);
        } else {
            source = new Rectangle(0, 0, mw, mh);
            target = fitted(mw, mh, width, height);
        }
        float[] lightness = luminance(rows, source, target.width, target.height);
        tone(lightness, options.contrast());
        if (options.sharpen()) {
            sharpen(lightness, target.width, target.height, SHARPEN_AMOUNT);
        }
        byte[] gray = Dithering.apply(lightness, target.width, target.height, palette, options.dither());
        for (int y = 0; y < target.height; y++) {
            System.arraycopy(gray, y * target.width, out, (target.y + y) * width + target.x, target.width);
        }
        return out;
    }

    /**
     * The largest part of an {@code mw x mh} master with the aspect ratio of {@code w x h}, centered on the focal
     * point as far as the master allows.
     */
    public static Rectangle crop(int mw, int mh, int w, int h, double focalX, double focalY) {
        int cw;
        int ch;
        if ((long) mw * h > (long) mh * w) {
            ch = mh;
            cw = (int) Math.max(1, Math.min(mw, Math.round(mh * (double) w / h)));
        } else {
            cw = mw;
            ch = (int) Math.max(1, Math.min(mh, Math.round(mw * (double) h / w)));
        }
        int x = (int) Math.round(focalX * mw - cw / 2.0);
        int y = (int) Math.round(focalY * mh - ch / 2.0);
        x = Math.max(0, Math.min(mw - cw, x));
        y = Math.max(0, Math.min(mh - ch, y));
        return new Rectangle(x, y, cw, ch);
    }

    /** Where the whole master goes in a {@code w x h} area (centered, aspect ratio kept). */
    public static Rectangle fitted(int mw, int mh, int w, int h) {
        double scale = Math.min(w / (double) mw, h / (double) mh);
        int fw = (int) Math.max(1, Math.min(w, Math.round(mw * scale)));
        int fh = (int) Math.max(1, Math.min(h, Math.round(mh * scale)));
        return new Rectangle((w - fw) / 2, (h - fh) / 2, fw, fh);
    }

    /** The source rectangle's luminance at {@code w x h}, as display values 0..1 (sRGB-encoded). */
    static float[] luminance(SrgbRows rows, Rectangle source, int w, int h) {
        int[] line = new int[rows.width()];
        float[] out = new float[w * h];
        Resampler.resample(source.width, source.height, 1, (y, values) -> {
            rows.row(source.y + y, line);
            for (int x = 0; x < source.width; x++) {
                values[x] = Srgb.luminance(line[source.x + x]);
            }
        }, w, h, (y, values) -> {
            for (int x = 0; x < w; x++) {
                out[y * w + x] = Srgb.perceptual(values[x]);
            }
        });
        return out;
    }

    /** Auto-levels (percentile clipping), gamma lift and S-curve, in place. */
    static void tone(float[] values, ConversionOptions.Contrast contrast) {
        double low = 0;
        double high = 1;
        if (contrast.clip() > 0) {
            int bins = 1024;
            int[] histogram = new int[bins];
            for (float v : values) {
                histogram[Math.max(0, Math.min(bins - 1, (int) (v * (bins - 1) + 0.5f)))]++;
            }
            low = percentile(histogram, values.length, contrast.clip()) / (double) (bins - 1);
            high = percentile(histogram, values.length, 1 - contrast.clip()) / (double) (bins - 1);
            if (high - low < 0.1) {
                // nearly flat picture (fog, a white wall): stretching would only amplify noise
                double mid = (high + low) / 2;
                low = Math.max(0, mid - 0.05);
                high = Math.min(1, mid + 0.05);
                if (high - low < 0.1) {
                    low = 0;
                    high = 1;
                }
            }
        }
        double range = high - low;
        double curve = contrast.curve();
        float[] lookup = new float[4097];
        for (int i = 0; i < lookup.length; i++) {
            double x = i / 4096.0;
            double v = Math.max(0, Math.min(1, (x - low) / range));
            if (contrast != ConversionOptions.Contrast.OFF) {
                v = Math.pow(v, GAMMA);
                double s = v * v * (3 - 2 * v);
                v = (1 - curve) * v + curve * s;
            }
            lookup[i] = (float) v;
        }
        for (int i = 0; i < values.length; i++) {
            float v = values[i];
            values[i] = lookup[Math.max(0, Math.min(4096, (int) (v * 4096 + 0.5f)))];
        }
    }

    /** The histogram bin below which {@code share} of the {@code total} values lie. */
    private static int percentile(int[] histogram, int total, double share) {
        long target = Math.round(total * share);
        long seen = 0;
        for (int i = 0; i < histogram.length; i++) {
            seen += histogram[i];
            if (seen > target) {
                return i;
            }
        }
        return histogram.length - 1;
    }

    /** Unsharp mask with a separable [1 4 6 4 1] / 16 blur, in place, clamped to 0..1. */
    static void sharpen(float[] values, int w, int h, float amount) {
        float[] tmp = new float[values.length];
        float[] blur = new float[values.length];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                tmp[row + x] = (values[row + clampIndex(x - 2, w)] + 4 * values[row + clampIndex(x - 1, w)]
                        + 6 * values[row + x] + 4 * values[row + clampIndex(x + 1, w)]
                        + values[row + clampIndex(x + 2, w)]) / 16f;
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                blur[y * w + x] = (tmp[clampIndex(y - 2, h) * w + x] + 4 * tmp[clampIndex(y - 1, h) * w + x]
                        + 6 * tmp[y * w + x] + 4 * tmp[clampIndex(y + 1, h) * w + x]
                        + tmp[clampIndex(y + 2, h) * w + x]) / 16f;
            }
        }
        for (int i = 0; i < values.length; i++) {
            values[i] = Math.max(0f, Math.min(1f, values[i] + amount * (values[i] - blur[i])));
        }
    }

    private static int clampIndex(int i, int n) {
        return i < 0 ? 0 : i >= n ? n - 1 : i;
    }
}
