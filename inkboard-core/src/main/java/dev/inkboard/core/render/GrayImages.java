package dev.inkboard.core.render;

import dev.inkboard.spi.render.GrayPalette;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;

/**
 * Pixel operations of the render pipeline on 8-bit grayscale images
 * ({@link BufferedImage#TYPE_BYTE_GRAY}): quantization to the gray levels of a display, lossless
 * rotation in steps of 90 degrees, PNG encoding. Pure functions, deterministic.
 */
public final class GrayImages {

    private GrayImages() {
    }

    public static BufferedImage create(int width, int height) {
        return new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
    }

    private static byte[] pixels(BufferedImage image) {
        if (image.getType() != BufferedImage.TYPE_BYTE_GRAY) {
            throw new IllegalArgumentException("Not an 8-bit grayscale image");
        }
        return ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
    }

    /**
     * Snaps every pixel to the nearest of the palette's gray levels, in place. No dithering: text
     * and lines stay sharp, and the result only depends on the pixel itself.
     */
    public static void quantize(BufferedImage image, GrayPalette palette) {
        byte[] lookup = new byte[256];
        for (int gray = 0; gray < 256; gray++) {
            lookup[gray] = (byte) palette.nearest(gray);
        }
        byte[] data = pixels(image);
        for (int i = 0; i < data.length; i++) {
            data[i] = lookup[data[i] & 0xFF];
        }
    }

    /**
     * Turns an image clockwise.
     *
     * @param degrees 0, 90, 180 or 270
     * @return a new image (the same one for 0 degrees); 90 and 270 swap width and height
     */
    public static BufferedImage rotate(BufferedImage source, int degrees) {
        if (degrees == 0) {
            return source;
        }
        int sw = source.getWidth();
        int sh = source.getHeight();
        byte[] from = pixels(source);
        boolean swap = degrees == 90 || degrees == 270;
        BufferedImage target = create(swap ? sh : sw, swap ? sw : sh);
        byte[] to = pixels(target);
        int tw = target.getWidth();
        for (int y = 0; y < sh; y++) {
            for (int x = 0; x < sw; x++) {
                int tx;
                int ty;
                switch (degrees) {
                    case 90 -> {
                        tx = sh - 1 - y;
                        ty = x;
                    }
                    case 180 -> {
                        tx = sw - 1 - x;
                        ty = sh - 1 - y;
                    }
                    case 270 -> {
                        tx = y;
                        ty = sw - 1 - x;
                    }
                    default -> throw new IllegalArgumentException("Invalid rotation " + degrees);
                }
                to[ty * tw + tx] = from[y * sw + x];
            }
        }
        return target;
    }

    /**
     * Encodes an image as 8-bit grayscale PNG (color type 0, bit depth 8) through the Java Image
     * I/O API. TwelveMonkeys ImageIO extends that API with further formats but has no PNG plugin,
     * so the writer is the one of the JDK.
     */
    public static byte[] toPng(BufferedImage image) {
        pixels(image);
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("png");
        if (!writers.hasNext()) {
            throw new IllegalStateException("No PNG writer available");
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 * 1024);
        try (ImageOutputStream out = new javax.imageio.stream.MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.write(image);
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException("PNG encoding failed", e);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }
}
