package dev.inkboard.photo.convert;

import dev.inkboard.spi.render.GrayPalette;

/**
 * Error diffusion to the exact gray levels of a palette, serpentine (left to right on even rows, right to left on
 * odd rows, kernel mirrored), so no directional "worms" appear. Works on display values 0..1 (the panel's levels are
 * evenly spaced in display value); the output bytes are the palette's own 8-bit values.
 */
public final class Dithering {

    private Dithering() {
    }

    public static byte[] apply(float[] values, int w, int h, GrayPalette palette, ConversionOptions.Dither dither) {
        int levels = palette.levels();
        float[] level = new float[levels];
        byte[] bytes = new byte[levels];
        for (int i = 0; i < levels; i++) {
            level[i] = palette.value(i) / 255f;
            bytes[i] = (byte) palette.value(i);
        }
        byte[] out = new byte[w * h];
        if (dither == ConversionOptions.Dither.OFF) {
            for (int i = 0; i < values.length; i++) {
                out[i] = bytes[nearest(values[i], levels)];
            }
            return out;
        }
        boolean atkinson = dither == ConversionOptions.Dither.ATKINSON;
        // three rows of error (Atkinson reaches two rows down), with a margin of 2 on both sides
        int stride = w + 4;
        float[][] error = new float[3][stride];
        for (int y = 0; y < h; y++) {
            boolean leftToRight = (y & 1) == 0;
            int dir = leftToRight ? 1 : -1;
            float[] current = error[0];
            float[] next = error[1];
            float[] after = error[2];
            for (int i = 0; i < w; i++) {
                int x = leftToRight ? i : w - 1 - i;
                int index = y * w + x;
                float wanted = values[index] + current[x + 2];
                int k = nearest(wanted, levels);
                out[index] = bytes[k];
                float e = wanted - level[k];
                if (atkinson) {
                    float part = e / 8f;
                    current[x + 2 + dir] += part;
                    current[x + 2 + 2 * dir] += part;
                    next[x + 2 - dir] += part;
                    next[x + 2] += part;
                    next[x + 2 + dir] += part;
                    after[x + 2] += part;
                } else {
                    current[x + 2 + dir] += e * 7f / 16f;
                    next[x + 2 - dir] += e * 3f / 16f;
                    next[x + 2] += e * 5f / 16f;
                    next[x + 2 + dir] += e / 16f;
                }
            }
            // shift the rows: the next row's errors become current, a fresh row at the end
            float[] done = error[0];
            java.util.Arrays.fill(done, 0f);
            error[0] = error[1];
            error[1] = error[2];
            error[2] = done;
        }
        return out;
    }

    /** Index of the level nearest to a display value (clamped to 0..1); levels are evenly spaced. */
    static int nearest(float value, int levels) {
        float v = value < 0f ? 0f : value > 1f ? 1f : value;
        return Math.round(v * (levels - 1));
    }
}
