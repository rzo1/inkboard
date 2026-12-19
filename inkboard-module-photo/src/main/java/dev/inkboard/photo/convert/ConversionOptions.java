package dev.inkboard.photo.convert;

import java.util.Locale;
import java.util.Objects;

/**
 * How a photo is turned into the target's gray image.
 *
 * @param fit      {@link Fit#FILL}: cover the area, cropped around the focal point; {@link Fit#FIT}: whole photo,
 *                 white bars
 * @param dither   error diffusion algorithm, or {@link Dither#OFF} (nearest gray level, posterized)
 * @param contrast strength of auto-levels and the S-curve
 * @param sharpen  unsharp mask after scaling
 * @param focalX   focal point 0..1 from the left (only {@code FILL} uses it)
 * @param focalY   focal point 0..1 from the top
 */
public record ConversionOptions(Fit fit, Dither dither, Contrast contrast, boolean sharpen, double focalX,
        double focalY) {

    public static final ConversionOptions DEFAULT = new ConversionOptions(Fit.FILL, Dither.FLOYD_STEINBERG,
            Contrast.MEDIUM, true, 0.5, 0.5);

    public ConversionOptions {
        Objects.requireNonNull(fit, "fit");
        Objects.requireNonNull(dither, "dither");
        Objects.requireNonNull(contrast, "contrast");
        focalX = clamp01(focalX);
        focalY = clamp01(focalY);
    }

    private static double clamp01(double value) {
        return Double.isFinite(value) ? Math.max(0, Math.min(1, value)) : 0.5;
    }

    public ConversionOptions withFocal(double x, double y) {
        return new ConversionOptions(fit, dither, contrast, sharpen, x, y);
    }

    /** Fill or fit. */
    public enum Fit {
        FILL, FIT;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Fit parse(String value) {
            return "fit".equals(value) ? FIT : FILL;
        }
    }

    /** Error diffusion kernels, both run serpentine (alternating direction per row). */
    public enum Dither {
        /** Floyd–Steinberg: the whole error to 4 neighbours; smooth, faithful tones. */
        FLOYD_STEINBERG("floyd"),
        /** Atkinson: 6/8 of the error to 6 neighbours; crisper, more contrast, highlights and shadows clip. */
        ATKINSON("atkinson"),
        /** No dithering: every pixel to the nearest gray level. */
        OFF("off");

        private final String id;

        Dither(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static Dither parse(String value) {
            for (Dither dither : values()) {
                if (dither.id.equals(value)) {
                    return dither;
                }
            }
            return FLOYD_STEINBERG;
        }
    }

    /**
     * Contrast strength.
     *
     * @param clip  share of the darkest and of the brightest pixels clipped by auto-levels (0: no stretch)
     * @param curve blend of the S-curve (0: linear)
     */
    public enum Contrast {
        OFF(0.0, 0.0),
        LOW(0.002, 0.12),
        MEDIUM(0.005, 0.25),
        HIGH(0.015, 0.45);

        private final double clip;
        private final double curve;

        Contrast(double clip, double curve) {
            this.clip = clip;
            this.curve = curve;
        }

        public double clip() {
            return clip;
        }

        public double curve() {
            return curve;
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Contrast parse(String value) {
            for (Contrast contrast : values()) {
                if (contrast.id().equals(value)) {
                    return contrast;
                }
            }
            return MEDIUM;
        }
    }
}
