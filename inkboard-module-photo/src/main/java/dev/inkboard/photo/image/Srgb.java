package dev.inkboard.photo.image;

/**
 * The sRGB transfer function and Rec. 709 luminance, through lookup tables (fast, deterministic: the same input
 * always gives the same output on every JVM).
 */
public final class Srgb {

    /** Rec. 709 / sRGB luminance weights of linear R, G, B. */
    public static final float WEIGHT_R = 0.2126f;
    public static final float WEIGHT_G = 0.7152f;
    public static final float WEIGHT_B = 0.0722f;

    private static final float[] TO_LINEAR = new float[256];
    private static final int ENCODE_STEPS = 4096;
    private static final int[] TO_8BIT = new int[ENCODE_STEPS + 1];
    private static final float[] TO_PERCEPTUAL = new float[ENCODE_STEPS + 1];

    static {
        for (int i = 0; i < 256; i++) {
            TO_LINEAR[i] = (float) decode(i / 255.0);
        }
        for (int i = 0; i <= ENCODE_STEPS; i++) {
            double encoded = encode(i / (double) ENCODE_STEPS);
            TO_PERCEPTUAL[i] = (float) encoded;
            TO_8BIT[i] = (int) Math.round(encoded * 255.0);
        }
    }

    private Srgb() {
    }

    /** sRGB-encoded 0..1 to linear light 0..1 (IEC 61966-2-1). */
    public static double decode(double v) {
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** Linear light 0..1 to sRGB-encoded 0..1. */
    public static double encode(double v) {
        return v <= 0.0031308 ? v * 12.92 : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
    }

    /** An 8-bit sRGB channel value as linear light. */
    public static float linear(int value) {
        return TO_LINEAR[value & 0xFF];
    }

    /** Linear light (clamped to 0..1) as an 8-bit sRGB channel value. */
    public static int to8bit(float linear) {
        return TO_8BIT[index(linear)];
    }

    /** Linear light (clamped to 0..1) as sRGB-encoded 0..1 ("perceptual" lightness of the display value). */
    public static float perceptual(float linear) {
        return TO_PERCEPTUAL[index(linear)];
    }

    private static int index(float linear) {
        if (!(linear > 0f)) {
            return 0;
        }
        if (linear >= 1f) {
            return ENCODE_STEPS;
        }
        return (int) (linear * ENCODE_STEPS + 0.5f);
    }

    /** Linear luminance of an sRGB pixel {@code 0xRRGGBB} (alpha ignored). */
    public static float luminance(int rgb) {
        return WEIGHT_R * TO_LINEAR[(rgb >> 16) & 0xFF] + WEIGHT_G * TO_LINEAR[(rgb >> 8) & 0xFF]
                + WEIGHT_B * TO_LINEAR[rgb & 0xFF];
    }
}
