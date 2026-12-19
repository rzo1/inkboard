package dev.inkboard.photo.image;

import dev.inkboard.photo.image.PhotoRejectedException.Reason;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

/**
 * Turns a JPEG upload into what is stored: the content is sniffed (only JPEG is accepted), the frame header's
 * dimensions ({@code SOFn}, {@link JpegHeader}) are checked against the pixel limit <em>before</em> anything is
 * decoded (decompression bomb guard), the picture is decoded with source subsampling so the decoded raster stays
 * within the master's size budget ({@link #subsampling}), converted to sRGB (ICC profiles, CMYK/YCCK, gray),
 * scaled down in linear light to a long edge of at most {@value #MASTER_LONG_EDGE} px, turned upright by the EXIF
 * orientation and re-encoded as JPEG without metadata. A small thumbnail is made from the master. The original
 * bytes are not kept.
 *
 * <p>Memory: the decoded raster has at most {@value #DECODE_BUDGET_PIXELS} pixels and a long edge below
 * 2 × {@value #MASTER_LONG_EDGE} (whatever the upload's size, 3–4 bytes per pixel on the heap). What subsampling
 * cannot bound: a JPEG with <em>multiple scans</em> (every progressive JPEG, and a baseline JPEG whose components
 * come in separate scans) is decoded by the JDK's libjpeg into a coefficient buffer of the whole picture in native
 * memory (about 2 bytes per pixel and full-resolution component, ~3 bytes per pixel for 4:2:0), so those uploads
 * have their own limit on that buffer ({@link #PROGRESSIVE_MAX_COEFFICIENT_BYTES}, computed from the frame header).
 * Time: every scan walks all blocks of its components and the native decode cannot be interrupted, so the number
 * of scans is limited too ({@link #MAX_SCANS}). The caller decodes one upload at a time ({@code PhotoUploads}).
 */
public final class PhotoNormalizer {

    /** Long edge of the stored master in pixels. */
    public static final int MASTER_LONG_EDGE = 2400;
    /** Long edge of the stored thumbnail in pixels. */
    public static final int THUMB_LONG_EDGE = 480;
    /** Hard cap of decoded pixels (source subsampling above). */
    public static final long DECODE_BUDGET_PIXELS = 16_000_000L;
    /**
     * Largest coefficient buffer of a progressive JPEG: libjpeg keeps all DCT coefficients in native memory
     * (outside the Java heap) whatever the subsampling: 2 bytes per pixel and full-resolution component, so 80 MB
     * are about 26 MP with 4:2:0 chroma (what cameras write), 13 MP with 4:4:4, 10 MP CMYK. One decode at a time.
     */
    public static final long PROGRESSIVE_MAX_COEFFICIENT_BYTES = 80L * 1024 * 1024;
    /**
     * Most scans a JPEG may have. Real files have one (baseline, interleaved), three or four (baseline, one per
     * component) or about 6–20 (progressive, also with optimized scan scripts); the decode time grows with
     * pixels × scans, so a few hundred empty scans in a small file could hold a CPU core and the upload slot for
     * minutes.
     */
    public static final int MAX_SCANS = 100;
    /** No side may be longer than this, whatever the pixel limit. */
    public static final int MAX_SIDE = 30_000;

    static final float MASTER_QUALITY = 0.9f;
    static final float THUMB_QUALITY = 0.8f;

    private PhotoNormalizer() {
    }

    /**
     * The stored form of a photo.
     *
     * @param master  sRGB JPEG, upright, long edge at most {@link #MASTER_LONG_EDGE}, no metadata
     * @param thumb   sRGB JPEG, long edge at most {@link #THUMB_LONG_EDGE}, no metadata
     * @param width   master width
     * @param height  master height
     * @param takenOn the date from EXIF, if any
     * @param source  the upload's frame header (size, components, progressive)
     */
    public record Normalized(byte[] master, byte[] thumb, int width, int height, Optional<LocalDate> takenOn,
            JpegHeader source) {

        public Normalized {
            Objects.requireNonNull(master, "master");
            Objects.requireNonNull(thumb, "thumb");
            Objects.requireNonNull(takenOn, "takenOn");
        }
    }

    /**
     * @param maxBytes  largest accepted upload
     * @param maxPixels largest accepted width × height as announced by the frame header
     * @throws PhotoRejectedException if the upload cannot become a photo
     */
    public static Normalized normalize(byte[] upload, long maxBytes, long maxPixels) {
        if (upload == null || upload.length == 0) {
            throw new PhotoRejectedException(Reason.EMPTY, "The upload is empty.");
        }
        if (upload.length > maxBytes) {
            throw new PhotoRejectedException(Reason.TOO_LARGE, "The file is larger than " + maxBytes + " bytes.");
        }
        JpegHeader header = JpegHeader.read(upload);
        checkDimensions(header, maxPixels);
        JpegHeader.Structure structure = JpegHeader.structure(upload);
        if (!structure.complete()) {
            throw new PhotoRejectedException(Reason.CORRUPT, "The JPEG is cut off (no end marker); upload it again.");
        }
        checkScans(header, structure);
        Exif exif = Exif.read(upload);
        Orientation.Pixels master;
        try {
            BufferedImage decoded = decode(upload, header);
            master = Orientation.apply(scale(new SrgbRows(decoded), MASTER_LONG_EDGE), exif.orientation());
        } catch (PhotoRejectedException e) {
            throw e;
        } catch (RuntimeException e) {
            // a broken ICC profile, an unexpected raster layout: the upload's fault, never a 500
            throw new PhotoRejectedException(Reason.CORRUPT, "The picture cannot be decoded.", e);
        }
        Orientation.Pixels thumb = scale(master, THUMB_LONG_EDGE);
        return new Normalized(ImageCodec.writeJpeg(master.width(), master.height(), master.data(), MASTER_QUALITY),
                ImageCodec.writeJpeg(thumb.width(), thumb.height(), thumb.data(), THUMB_QUALITY),
                master.width(), master.height(), exif.taken().map(java.time.LocalDateTime::toLocalDate), header);
    }

    /** Decodes with the subsampling of {@link #subsampling}; damaged data is {@link Reason#CORRUPT}. */
    static BufferedImage decode(byte[] upload, JpegHeader header) {
        BufferedImage decoded;
        try (ImageCodec.Opened opened = ImageCodec.open(upload)) {
            // defense in depth: the limits were checked on the guard's frame header; decode only if the decoder
            // reads the same one (a marker desync would otherwise decode a frame nobody checked)
            java.awt.Dimension size = opened.size();
            if (size.width != header.width() || size.height != header.height()) {
                throw new PhotoRejectedException(Reason.CORRUPT, "The JPEG's frame headers are inconsistent.");
            }
            decoded = opened.read(subsampling(header.width(), header.height()));
        } catch (PhotoRejectedException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new PhotoRejectedException(Reason.CORRUPT, "The picture cannot be decoded.", e);
        }
        if (decoded == null || decoded.getWidth() < 1 || decoded.getHeight() < 1) {
            throw new PhotoRejectedException(Reason.CORRUPT, "The picture cannot be decoded.");
        }
        return decoded;
    }

    /**
     * The decompression bomb guard, from the frame header only: the configured pixel limit, at most
     * {@link #MAX_SIDE} per side, and progressive JPEGs at most {@link #PROGRESSIVE_MAX_COEFFICIENT_BYTES} of
     * coefficients (multi-scan baseline JPEGs are checked by {@link #checkScans}, which needs the whole file).
     */
    static void checkDimensions(JpegHeader header, long maxPixels) {
        checkDimensions(header, maxPixels, header.progressive());
    }

    /**
     * The guard on the scans, from walking the file (nothing decoded): at most {@link #MAX_SCANS} scans, and a
     * baseline JPEG that libjpeg decodes in multiple scans gets the same coefficient limit as a progressive one.
     */
    static void checkScans(JpegHeader header, JpegHeader.Structure structure) {
        if (structure.scans() > MAX_SCANS) {
            throw new PhotoRejectedException(Reason.TOO_MANY_SCANS, "The JPEG consists of " + structure.scans()
                    + " scans; at most " + MAX_SCANS + " are accepted (save it as a normal JPEG).");
        }
        checkDimensions(header, Long.MAX_VALUE, header.progressive() || structure.multiScan());
    }

    private static void checkDimensions(JpegHeader header, long maxPixels, boolean buffered) {
        int width = header.width();
        int height = header.height();
        long pixels = header.pixels();
        if (pixels > maxPixels || width > MAX_SIDE || height > MAX_SIDE) {
            throw new PhotoRejectedException(Reason.TOO_MANY_PIXELS, "The picture has " + width + " x " + height
                    + " pixels; at most " + maxPixels / 1_000_000 + " megapixels and " + MAX_SIDE
                    + " pixels per side are accepted.");
        }
        if (buffered && header.coefficientBytes() > PROGRESSIVE_MAX_COEFFICIENT_BYTES) {
            long limit = PROGRESSIVE_MAX_COEFFICIENT_BYTES * pixels / header.coefficientBytes();
            throw new PhotoRejectedException(Reason.TOO_MANY_PIXELS, "The picture has " + width + " x " + height
                    + " pixels; " + (header.progressive() ? "progressive" : "multi-scan")
                    + " JPEGs like this one are accepted up to about " + limit / 1_000_000
                    + " megapixels (save it as a normal baseline JPEG instead).");
        }
    }

    /**
     * The subsampling factor of the decode: the largest one that still leaves a long edge of at least
     * {@link #MASTER_LONG_EDGE} (the high-quality downscale does the rest), so the decoded long edge stays below
     * twice the master's; raised further if the decoded picture would exceed {@link #DECODE_BUDGET_PIXELS}
     * (very wide panoramas).
     */
    static int subsampling(int width, int height) {
        int longEdge = Math.max(width, height);
        int factor = Math.max(1, longEdge / MASTER_LONG_EDGE);
        while ((long) ceilDiv(width, factor) * ceilDiv(height, factor) > DECODE_BUDGET_PIXELS) {
            factor++;
        }
        return factor;
    }

    private static int ceilDiv(int a, int b) {
        return (a + b - 1) / b;
    }

    /** Target size with the long edge at most {@code longEdge}, aspect ratio kept, at least 1 x 1. */
    static int[] fitted(int width, int height, int longEdge) {
        int longest = Math.max(width, height);
        if (longest <= longEdge) {
            return new int[] {width, height};
        }
        double scale = longEdge / (double) longest;
        return new int[] {Math.max(1, (int) Math.round(width * scale)), Math.max(1, (int) Math.round(height * scale))};
    }

    /** Scales decoded rows to the long edge (never up), in linear light. */
    static Orientation.Pixels scale(SrgbRows rows, int longEdge) {
        int w = rows.width();
        int h = rows.height();
        int[] size = fitted(w, h, longEdge);
        int[] line = new int[w];
        if (size[0] == w && size[1] == h) {
            int[] data = new int[w * h];
            for (int y = 0; y < h; y++) {
                rows.row(y, line);
                System.arraycopy(line, 0, data, y * w, w);
            }
            return new Orientation.Pixels(w, h, data);
        }
        return resampleRgb(w, h, (y, out) -> rows.row(y, out), size[0], size[1]);
    }

    /** Scales packed pixels to the long edge (never up), in linear light. */
    static Orientation.Pixels scale(Orientation.Pixels pixels, int longEdge) {
        int[] size = fitted(pixels.width(), pixels.height(), longEdge);
        if (size[0] == pixels.width() && size[1] == pixels.height()) {
            return pixels;
        }
        int w = pixels.width();
        return resampleRgb(w, pixels.height(), (y, out) -> System.arraycopy(pixels.data(), y * w, out, 0, w),
                size[0], size[1]);
    }

    @FunctionalInterface
    interface IntRows {
        void row(int y, int[] out);
    }

    private static Orientation.Pixels resampleRgb(int w, int h, IntRows rows, int dw, int dh) {
        int[] line = new int[w];
        int[] out = new int[dw * dh];
        Resampler.resample(w, h, 3, (y, values) -> {
            rows.row(y, line);
            for (int x = 0; x < w; x++) {
                int rgb = line[x];
                values[3 * x] = Srgb.linear(rgb >> 16);
                values[3 * x + 1] = Srgb.linear(rgb >> 8);
                values[3 * x + 2] = Srgb.linear(rgb);
            }
        }, dw, dh, (y, values) -> {
            int base = y * dw;
            for (int x = 0; x < dw; x++) {
                out[base + x] = (Srgb.to8bit(values[3 * x]) << 16) | (Srgb.to8bit(values[3 * x + 1]) << 8)
                        | Srgb.to8bit(values[3 * x + 2]);
            }
        });
        return new Orientation.Pixels(dw, dh, out);
    }
}
