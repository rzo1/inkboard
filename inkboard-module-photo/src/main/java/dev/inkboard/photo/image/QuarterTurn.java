package dev.inkboard.photo.image;

import java.awt.image.BufferedImage;
import java.util.Objects;

/**
 * Turning a stored photo by quarter turns (the owner's "nach links / rechts drehen" when a camera wrote no or a wrong
 * EXIF orientation): the master is decoded, turned and encoded again (one more JPEG generation at the master's
 * quality), the thumbnail is made anew from the turned master, and the focal point turns with the picture.
 */
public final class QuarterTurn {

    private QuarterTurn() {
    }

    /**
     * A turned photo.
     *
     * @param master sRGB JPEG, upright after the turn, no metadata
     * @param thumb  the thumbnail of the turned master
     * @param width  width of the turned master
     * @param height height of the turned master
     */
    public record Turned(byte[] master, byte[] thumb, int width, int height) {

        public Turned {
            Objects.requireNonNull(master, "master");
            Objects.requireNonNull(thumb, "thumb");
        }
    }

    /** Whether {@code degrees} is a clockwise quarter turn this class can apply: 90, 180 or 270. */
    public static boolean valid(int degrees) {
        return degrees == 90 || degrees == 180 || degrees == 270;
    }

    /** The EXIF orientation that performs the clockwise turn (6: 90°, 3: 180°, 8: 270°). */
    static int orientation(int degrees) {
        return switch (degrees) {
            case 90 -> 6;
            case 180 -> 3;
            case 270 -> 8;
            default -> throw new IllegalArgumentException("degrees must be 90, 180 or 270");
        };
    }

    /**
     * The focal point after turning the picture clockwise: a point at {@code (x, y)} (0..1 from the left / top) lands
     * at {@code (1 - y, x)} after 90°, {@code (1 - x, 1 - y)} after 180° and {@code (y, 1 - x)} after 270°.
     *
     * @return {@code {x, y}}
     */
    public static double[] focal(double x, double y, int degrees) {
        return switch (degrees) {
            case 90 -> new double[] {1 - y, x};
            case 180 -> new double[] {1 - x, 1 - y};
            case 270 -> new double[] {y, 1 - x};
            default -> throw new IllegalArgumentException("degrees must be 90, 180 or 270");
        };
    }

    /**
     * Turns a stored master (written by {@link PhotoNormalizer}) clockwise by {@code degrees}.
     *
     * @throws IllegalArgumentException for other angles than 90, 180, 270
     */
    public static Turned turn(byte[] master, int degrees) {
        int orientation = orientation(degrees);
        BufferedImage image = ImageCodec.readJpeg(master);
        int w = image.getWidth();
        int h = image.getHeight();
        int[] rgb = image.getRGB(0, 0, w, h, null, 0, w);
        for (int i = 0; i < rgb.length; i++) {
            rgb[i] &= 0xFFFFFF;
        }
        Orientation.Pixels turned = Orientation.apply(new Orientation.Pixels(w, h, rgb), orientation);
        Orientation.Pixels thumb = PhotoNormalizer.scale(turned, PhotoNormalizer.THUMB_LONG_EDGE);
        return new Turned(ImageCodec.writeJpeg(turned.width(), turned.height(), turned.data(),
                PhotoNormalizer.MASTER_QUALITY),
                ImageCodec.writeJpeg(thumb.width(), thumb.height(), thumb.data(), PhotoNormalizer.THUMB_QUALITY),
                turned.width(), turned.height());
    }
}
