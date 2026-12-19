package dev.inkboard.photo.image;

/**
 * Applies an EXIF orientation (1..8) to a picture of packed pixels, so the result is upright as the camera meant it.
 */
public final class Orientation {

    private Orientation() {
    }

    /** A picture of packed {@code 0xRRGGBB} pixels, row by row. */
    public record Pixels(int width, int height, int[] data) {
    }

    /** Whether the orientation swaps width and height (5..8). */
    public static boolean swapsAxes(int orientation) {
        return orientation >= 5 && orientation <= 8;
    }

    /** The upright picture; the same instance for orientation 1 (or an invalid value). */
    public static Pixels apply(Pixels source, int orientation) {
        if (orientation < 2 || orientation > 8) {
            return source;
        }
        int w = source.width();
        int h = source.height();
        boolean swap = swapsAxes(orientation);
        int dw = swap ? h : w;
        int dh = swap ? w : h;
        int[] from = source.data();
        int[] to = new int[from.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int dx;
                int dy;
                switch (orientation) {
                    case 2 -> { // mirrored horizontally
                        dx = w - 1 - x;
                        dy = y;
                    }
                    case 3 -> { // turned 180°
                        dx = w - 1 - x;
                        dy = h - 1 - y;
                    }
                    case 4 -> { // mirrored vertically
                        dx = x;
                        dy = h - 1 - y;
                    }
                    case 5 -> { // transposed
                        dx = y;
                        dy = x;
                    }
                    case 6 -> { // turn 90° clockwise
                        dx = h - 1 - y;
                        dy = x;
                    }
                    case 7 -> { // transversed
                        dx = h - 1 - y;
                        dy = w - 1 - x;
                    }
                    default -> { // 8: turn 90° counter-clockwise
                        dx = y;
                        dy = w - 1 - x;
                    }
                }
                to[dy * dw + dx] = from[y * w + x];
            }
        }
        return new Pixels(dw, dh, to);
    }
}
