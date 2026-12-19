package dev.inkboard.app;

import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import javax.imageio.ImageIO;

/**
 * What a PNG really is, read from its header and its pixels.
 *
 * @param width     IHDR width
 * @param height    IHDR height
 * @param bitDepth  IHDR bit depth (8 for 8-bit grayscale)
 * @param colorType IHDR color type (0 = grayscale)
 * @param grays     the distinct gray values of all pixels
 */
record PngInfo(int width, int height, int bitDepth, int colorType, Set<Integer> grays) {

    private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    static PngInfo of(byte[] png) throws IOException {
        if (png.length < 33 || !Arrays.equals(Arrays.copyOf(png, 8), SIGNATURE)) {
            throw new IOException("Not a PNG");
        }
        ByteBuffer header = ByteBuffer.wrap(png, 8, 25);
        header.getInt();
        byte[] type = new byte[4];
        header.get(type);
        if (!"IHDR".equals(new String(type, java.nio.charset.StandardCharsets.US_ASCII))) {
            throw new IOException("First chunk is not IHDR");
        }
        int width = header.getInt();
        int height = header.getInt();
        int bitDepth = header.get() & 0xFF;
        int colorType = header.get() & 0xFF;
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        Raster raster = image.getRaster();
        Set<Integer> grays = new TreeSet<>();
        int[] row = new int[image.getWidth() * raster.getNumBands()];
        for (int y = 0; y < image.getHeight(); y++) {
            raster.getPixels(0, y, image.getWidth(), 1, row);
            for (int value : row) {
                grays.add(value);
            }
        }
        return new PngInfo(width, height, bitDepth, colorType, grays);
    }
}
