package dev.inkboard.spi.render;

import java.awt.Color;

/**
 * The gray tones a target can show: {@code levels} evenly spaced values from black to white.
 * Widgets that pick their fills from here get exactly these tones in the final image; anything in
 * between (anti-aliasing) is snapped to the nearest level by the core.
 */
public final class GrayPalette {

    private final int[] values;
    private final Color[] colors;

    /** @param levels number of gray levels, 2..256 */
    public GrayPalette(int levels) {
        if (levels < 2 || levels > 256) {
            throw new IllegalArgumentException("Invalid number of gray levels " + levels);
        }
        values = new int[levels];
        colors = new Color[levels];
        for (int i = 0; i < levels; i++) {
            // rounded, so 16 levels give 0, 17, 34, ..., 255
            values[i] = (i * 255 * 2 + (levels - 1)) / (2 * (levels - 1));
            colors[i] = new Color(values[i], values[i], values[i]);
        }
    }

    public int levels() {
        return values.length;
    }

    /** The 8-bit gray value (0 = black, 255 = white) of a level index, 0 = black. */
    public int value(int index) {
        return values[index];
    }

    /** The color of a level index, 0 = black, {@code levels() - 1} = white. */
    public Color gray(int index) {
        return colors[Math.max(0, Math.min(colors.length - 1, index))];
    }

    /** The level nearest to a brightness between 0.0 (black) and 1.0 (white). */
    public Color shade(double brightness) {
        double clamped = Math.max(0.0, Math.min(1.0, brightness));
        return colors[(int) Math.round(clamped * (colors.length - 1))];
    }

    /** The 8-bit value of the level nearest to an 8-bit gray value. */
    public int nearest(int gray) {
        int index = (gray * (values.length - 1) * 2 + 255) / 510;
        return values[index];
    }

    public Color black() {
        return colors[0];
    }

    public Color white() {
        return colors[colors.length - 1];
    }

    /** Dark gray for secondary text (about 30 % brightness). */
    public Color dark() {
        return shade(0.3);
    }

    /** Medium gray for lines and markers (about 55 % brightness). */
    public Color medium() {
        return shade(0.55);
    }

    /** Light gray for backgrounds (about 85 % brightness). */
    public Color light() {
        return shade(0.85);
    }
}
