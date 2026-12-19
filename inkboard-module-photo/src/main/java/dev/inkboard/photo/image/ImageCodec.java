package dev.inkboard.photo.image;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Iterator;
import java.util.Locale;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.event.IIOReadWarningListener;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Reading and writing of JPEG with explicitly chosen codecs: TwelveMonkeys' reader (CMYK and YCCK, broken ICC
 * profiles, everything phones produce; it decodes through the JDK's libjpeg) and the JDK's writer. The reader comes
 * from the {@code ImageIO} registry (TwelveMonkeys' JPEG reader needs its registration: it delegates to the JDK's),
 * but TwelveMonkeys is chosen explicitly whatever the registration order; if it is not registered yet (class loader
 * of the web application), the plugins are scanned once. Streams stay in memory (no temp files).
 */
public final class ImageCodec {

    private static final String TWELVEMONKEYS = "com.twelvemonkeys.";
    private static volatile boolean scanned;

    private ImageCodec() {
    }

    /** An opened JPEG; close it. */
    public static final class Opened implements AutoCloseable {

        private final ImageReader reader;
        private final ImageInputStream stream;
        private volatile String truncated;

        Opened(ImageReader reader, ImageInputStream stream) {
            this.reader = reader;
            this.stream = stream;
            // libjpeg reports a cut-off file only as a warning and fills the rest with gray
            reader.addIIOReadWarningListener(new IIOReadWarningListener() {
                @Override
                public void warningOccurred(ImageReader source, String warning) {
                    if (warning != null && warning.toLowerCase(Locale.ROOT).contains("premature end")) {
                        truncated = warning;
                    }
                }
            });
        }

        /**
         * The size of the first image as the decoder reads it from the frame header (no pixels are decoded).
         *
         * @throws IOException if the decoder cannot read the header
         */
        public java.awt.Dimension size() throws IOException {
            return new java.awt.Dimension(reader.getWidth(0), reader.getHeight(0));
        }

        /**
         * Decodes the first image, keeping every {@code subsampling}-th pixel in both directions (the decoder
         * subsamples while decoding: the raster has only the kept pixels).
         *
         * @throws IOException if the data is damaged or cut off
         */
        public BufferedImage read(int subsampling) throws IOException {
            ImageReadParam param = reader.getDefaultReadParam();
            if (subsampling > 1) {
                param.setSourceSubsampling(subsampling, subsampling, 0, 0);
            }
            BufferedImage image = reader.read(0, param);
            if (truncated != null) {
                throw new IOException("The JPEG is cut off: " + truncated);
            }
            return image;
        }

        @Override
        public void close() {
            reader.dispose();
            try {
                stream.close();
            } catch (IOException e) {
                // in memory: nothing to release
            }
        }
    }

    /** Opens a reader for JPEG {@code bytes}; metadata is not parsed by the reader. */
    public static Opened open(byte[] bytes) {
        ImageReader reader = reader();
        ImageInputStream stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes));
        reader.setInput(stream, true, true);
        return new Opened(reader, stream);
    }

    /** TwelveMonkeys' JPEG reader, else (not registered at all) the JDK's. */
    static ImageReader reader() {
        ImageReader found = find(true);
        if (found == null && !scanned) {
            scanned = true;
            ImageIO.scanForPlugins();
            found = find(true);
        }
        if (found == null) {
            found = find(false);
        }
        if (found == null) {
            throw new IllegalStateException("No JPEG reader available");
        }
        return found;
    }

    private static ImageReader find(boolean twelveMonkeys) {
        ImageReader chosen = null;
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("jpeg");
        while (readers.hasNext()) {
            ImageReader reader = readers.next();
            boolean match = !twelveMonkeys || reader.getClass().getName().startsWith(TWELVEMONKEYS);
            if (chosen == null && match) {
                chosen = reader;
            } else {
                reader.dispose();
            }
        }
        return chosen;
    }

    /** Decodes a stored JPEG (a master or thumbnail written by {@link #writeJpeg}). */
    public static BufferedImage readJpeg(byte[] jpeg) {
        try (Opened opened = open(jpeg)) {
            return opened.read(1);
        } catch (IOException e) {
            throw new UncheckedIOException("Stored JPEG cannot be decoded", e);
        }
    }

    /**
     * Encodes packed {@code 0xRRGGBB} pixels as a baseline JPEG without any metadata besides the JFIF header (no
     * EXIF, no GPS, no ICC profile: the pixels are sRGB, which is what a JPEG without profile means).
     */
    public static byte[] writeJpeg(int width, int height, int[] rgb, float quality) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, width, height, rgb, 0, width);
        ImageWriter writer = jpegWriter();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(Math.max(16 * 1024, width * height / 4));
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(out);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new IIOImage(image, null, null), param);
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException("JPEG encoding failed", e);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    /** The JDK's JPEG writer if present (deterministic output), else whatever writer is registered. */
    private static ImageWriter jpegWriter() {
        ImageWriter fallback = null;
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        while (writers.hasNext()) {
            ImageWriter writer = writers.next();
            if (writer.getClass().getName().startsWith("com.sun.imageio.")) {
                if (fallback != null) {
                    fallback.dispose();
                }
                return writer;
            }
            if (fallback == null) {
                fallback = writer;
            } else {
                writer.dispose();
            }
        }
        if (fallback == null) {
            throw new IllegalStateException("No JPEG writer available");
        }
        return fallback;
    }
}
