package dev.inkboard.photo.image;

import dev.inkboard.photo.image.PhotoRejectedException.Reason;
import java.nio.charset.StandardCharsets;

/**
 * What an upload is, from its bytes alone (never from a file name or the {@code Content-Type} a browser sends), and
 * the frame header of a JPEG, read without decoding anything.
 *
 * <p>Only JPEG is accepted (phones deliver JPEG, iPhone Safari converts HEIC to JPEG
 * on upload). Everything else is refused with {@link Reason#UNSUPPORTED_FORMAT} (or {@link Reason#HEIC} for
 * HEIC/HEIF) and a message that names what the file looks like.
 *
 * <p>The header is found by walking the marker segments up to the first frame header ({@code SOFn}): its height,
 * width and number of components, and whether the frame is progressive. A missing frame header, a frame without
 * a height (defined later by a {@code DNL} segment), or a coding process the JDK's decoder does not support
 * (lossless, arithmetic, hierarchical) is refused as {@link Reason#CORRUPT} before any pixel is decoded.
 *
 * @param width       samples per line
 * @param height      lines
 * @param components  number of color components (1 gray, 3 YCbCr/RGB, 4 CMYK/YCCK)
 * @param progressive whether the frame is progressive ({@code SOF2})
 * @param coefficientBytes memory of the DCT coefficients of the whole picture (2 bytes per coefficient, 64 per
 *                         8 × 8 block of every component at its own sampling): what a progressive decode buffers
 */
public record JpegHeader(int width, int height, int components, boolean progressive, long coefficientBytes) {

    /** Bound on the number of marker segments walked before the frame header. */
    static final int MAX_SEGMENTS = 10_000;

    /** Whether the bytes start like a JPEG ({@code FF D8 FF}). */
    public static boolean isJpeg(byte[] bytes) {
        return bytes != null && bytes.length >= 3 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF;
    }

    /**
     * Refuses everything that is not a JPEG.
     *
     * @throws PhotoRejectedException {@link Reason#HEIC} for HEIC/HEIF, {@link Reason#UNSUPPORTED_FORMAT} for
     *                                anything else that is not a JPEG
     */
    public static void requireJpeg(byte[] bytes) {
        if (isJpeg(bytes)) {
            return;
        }
        if (isHeif(bytes)) {
            throw new PhotoRejectedException(Reason.HEIC,
                    "Only JPEG photos are supported, this is HEIC/HEIF. On the iPhone: Settings > Camera > Formats > "
                            + "Most Compatible, or choose the photo in Safari, which converts HEIC to JPEG on upload.");
        }
        String what = describe(bytes);
        throw new PhotoRejectedException(Reason.UNSUPPORTED_FORMAT, "Only JPEG photos are supported"
                + (what.isEmpty() ? "" : ", this is " + what) + ". On the iPhone: Settings > Camera > Formats > "
                + "Most Compatible, or choose the photo in Safari, which converts HEIC to JPEG on upload.");
    }

    /**
     * Sniffs the bytes and reads the JPEG frame header.
     *
     * @throws PhotoRejectedException if the bytes are not a JPEG ({@link #requireJpeg}) or have no usable frame
     *                                header ({@link Reason#CORRUPT})
     */
    public static JpegHeader read(byte[] b) {
        requireJpeg(b);
        int pos = 2;
        int segments = 0;
        while (segments++ < MAX_SEGMENTS) {
            pos = nextMarker(b, pos, false);
            if (pos < 0 || pos + 4 > b.length) {
                break;
            }
            int marker = b[pos + 1] & 0xFF;
            if (marker == 0xD9 || marker == 0xDA) {
                break; // end of image or start of scan before any frame header
            }
            int length = ((b[pos + 2] & 0xFF) << 8) | (b[pos + 3] & 0xFF);
            if (length < 2) {
                throw corrupt("The JPEG's segments are damaged.");
            }
            if (isFrame(marker)) {
                if (length < 8 || pos + 2 + 8 > b.length) {
                    throw corrupt("The JPEG's frame header is cut off.");
                }
                if (marker != 0xC0 && marker != 0xC1 && marker != 0xC2) {
                    throw corrupt("This JPEG uses a coding process that cannot be decoded here (SOF"
                            + (marker - 0xC0) + "); save it as a normal JPEG.");
                }
                if ((b[pos + 4] & 0xFF) != 8) {
                    throw corrupt("This JPEG has " + (b[pos + 4] & 0xFF) + " bits per sample; only 8 are supported.");
                }
                int height = ((b[pos + 5] & 0xFF) << 8) | (b[pos + 6] & 0xFF);
                int width = ((b[pos + 7] & 0xFF) << 8) | (b[pos + 8] & 0xFF);
                int components = b[pos + 9] & 0xFF;
                if (width < 1 || height < 1) {
                    throw corrupt("The JPEG's frame header has no size.");
                }
                if (components != 1 && components != 3 && components != 4) {
                    throw corrupt("The JPEG has " + components + " color components.");
                }
                if (length < 8 + 3 * components || pos + 2 + length > b.length) {
                    throw corrupt("The JPEG's frame header is cut off.");
                }
                return new JpegHeader(width, height, components, marker == 0xC2,
                        coefficientBytes(b, pos + 10, components, width, height));
            }
            pos += 2 + length;
        }
        throw corrupt("The JPEG has no frame header (the file is cut off or damaged).");
    }

    /**
     * The scan structure of a JPEG, from walking all of it ({@link #structure}).
     *
     * @param complete  whether the walk reached the end-of-image marker ({@link #complete})
     * @param scans     number of start-of-scan ({@code SOS}) segments before it
     * @param multiScan whether libjpeg decodes the file in multiple scans and therefore buffers the coefficients of
     *                  the whole picture: more than one scan, or a scan with fewer components than the frame
     *                  ({@code jdinput.c}: {@code has_multiple_scans = comps_in_scan < num_components ||
     *                  progressive_mode}). A baseline JPEG with one scan per component is such a file.
     */
    public record Structure(boolean complete, int scans, boolean multiScan) {
    }

    /**
     * Whether the JPEG reaches its end-of-image marker: the marker segments and the entropy-coded data of every
     * scan are walked (stuffed {@code FF 00} and restart markers are data) until {@code EOI}. A file that is cut
     * off (an interrupted upload, a partial copy) never gets there. Bytes after {@code EOI} (some phones append
     * further pictures) are ignored.
     */
    public static boolean complete(byte[] b) {
        return structure(b).complete();
    }

    /**
     * Walks the marker segments and the entropy-coded data of every scan up to {@code EOI} (see {@link #complete})
     * and counts the scans. Linear in the file size; nothing is decoded.
     *
     * @throws PhotoRejectedException {@link Reason#CORRUPT} for a marker that cannot be decoded safely
     *                                ({@link #nextMarker}) or a second frame header
     */
    public static Structure structure(byte[] b) {
        int pos = 2;
        int segments = 0;
        int scans = 0;
        int frameComponents = 0;
        boolean frameSeen = false;
        boolean partialScan = false;
        while (true) {
            pos = nextMarker(b, pos, scans > 0);
            if (pos < 0) {
                return new Structure(false, scans, scans > 1 || partialScan);
            }
            int marker = b[pos + 1] & 0xFF;
            if (marker == 0xD9) {
                return new Structure(true, scans, scans > 1 || partialScan);
            }
            if (pos + 4 > b.length || segments++ > MAX_SEGMENTS) {
                return new Structure(false, scans, scans > 1 || partialScan);
            }
            int length = ((b[pos + 2] & 0xFF) << 8) | (b[pos + 3] & 0xFF);
            if (length < 2) {
                return new Structure(false, scans, scans > 1 || partialScan);
            }
            if (isFrame(marker)) {
                if (frameSeen) {
                    throw corrupt("The JPEG has more than one frame header.");
                }
                frameSeen = true;
                if (length >= 8 && pos + 9 < b.length) {
                    frameComponents = b[pos + 9] & 0xFF;
                }
            }
            if (marker == 0xDA) {
                scans++;
                int inScan = length >= 3 && pos + 4 < b.length ? b[pos + 4] & 0xFF : 0;
                if (inScan < frameComponents) {
                    partialScan = true;
                }
            }
            // after a scan, nextMarker walks its entropy-coded data: stuffed FF 00 and RSTn are skipped there
            pos += 2 + length;
        }
    }

    /** Coefficient memory from the components' sampling factors (as libjpeg sizes its coefficient arrays). */
    private static long coefficientBytes(byte[] b, int first, int components, int width, int height) {
        int hMax = 1;
        int vMax = 1;
        for (int c = 0; c < components; c++) {
            int factors = b[first + 3 * c + 1] & 0xFF;
            hMax = Math.max(hMax, factors >> 4);
            vMax = Math.max(vMax, factors & 0x0F);
        }
        long bytes = 0;
        for (int c = 0; c < components; c++) {
            int factors = b[first + 3 * c + 1] & 0xFF;
            int h = Math.max(1, factors >> 4);
            int v = Math.max(1, factors & 0x0F);
            // blocks rounded up to whole MCUs of the component
            long columns = Math.ceilDiv(Math.ceilDiv((long) width * h, hMax), 8L * h) * h;
            long rows = Math.ceilDiv(Math.ceilDiv((long) height * v, vMax), 8L * v) * v;
            bytes += columns * rows * 64 * 2;
        }
        return bytes;
    }

    /**
     * The position of the {@code FF} of the next marker the decoder acts on, starting at a segment boundary
     * {@code pos}, or {@code -1} if the data ends first.
     *
     * <p>The guard must check exactly the frame header and the scans the decoder uses, so this follows the decoder
     * chain byte for byte instead of assuming a well-formed file (adversary round 2: a generic walk that jumps over
     * {@code FF 00 <length>} lands somewhere else than the decoder, and a frame header in the skipped bytes was
     * decoded without any limit):
     * <ul>
     * <li>Up to the first {@code SOS}, TwelveMonkeys' {@code JPEGSegmentImageInputStream} decides what libjpeg sees:
     *     a byte pair that is not one of its known markers ({@code FF 00}, {@code RSTn}, reserved markers) is
     *     discarded together with every byte up to the next {@code FF}, like libjpeg's {@code next_marker}; known
     *     markers are segments with a length field. Markers that TwelveMonkeys reads with a length but libjpeg
     *     treats differently or refuses ({@code TEM}, {@code DNL}, a second {@code SOI}, {@code DHP}, {@code EXP},
     *     JPEG-LS) are refused here.</li>
     * <li>From the first {@code SOS} on the bytes go to libjpeg unchanged: {@code next_marker} discards non-marker
     *     bytes and {@code FF 00}, {@code RSTn} and {@code TEM} are standalone, {@code DNL} is skipped by its
     *     length, and any other unknown marker is a fatal libjpeg error, refused here.</li>
     * </ul>
     *
     * @throws PhotoRejectedException {@link Reason#CORRUPT} for a refused marker
     */
    static int nextMarker(byte[] b, int pos, boolean afterFirstScan) {
        while (true) {
            while (pos < b.length && (b[pos] & 0xFF) != 0xFF) {
                pos++; // extraneous bytes
            }
            while (pos + 1 < b.length && (b[pos + 1] & 0xFF) == 0xFF) {
                pos++; // fill bytes
            }
            if (pos + 1 >= b.length) {
                return -1;
            }
            int marker = b[pos + 1] & 0xFF;
            boolean segment = isFrame(marker) || marker == 0xC4 || marker == 0xCC || marker == 0xD9
                    || marker == 0xDA || marker == 0xDB || marker == 0xDD || (marker >= 0xE0 && marker <= 0xEF)
                    || marker == 0xFE;
            if (segment || (afterFirstScan && marker == 0xDC)) {
                return pos;
            }
            boolean standalone = marker == 0x00 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7);
            boolean twelveMonkeysSkips = marker == 0x00 || (marker >= 0x02 && marker <= 0xBF) || marker == 0xC8
                    || (marker >= 0xD0 && marker <= 0xD7) || (marker >= 0xF0 && marker <= 0xFD && marker != 0xF7
                            && marker != 0xF8);
            if (afterFirstScan ? standalone : twelveMonkeysSkips) {
                pos += 2; // the next round discards everything up to the next FF
                continue;
            }
            throw corrupt(String.format(java.util.Locale.ROOT,
                    "The JPEG contains a marker (FF %02X) that cannot be decoded safely.", marker));
        }
    }

    /** {@code SOFn}: C0..CF without DHT (C4), JPG (C8) and DAC (CC). */
    private static boolean isFrame(int marker) {
        return marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
    }

    public long pixels() {
        return (long) width * height;
    }

    private static PhotoRejectedException corrupt(String message) {
        return new PhotoRejectedException(Reason.CORRUPT, message);
    }

    /** ISO base media file with an HEIF brand ({@code ftypheic}, {@code mif1}, ...). */
    static boolean isHeif(byte[] bytes) {
        if (bytes == null || bytes.length < 12 || !ascii(bytes, 4, 4).equals("ftyp")) {
            return false;
        }
        String brand = ascii(bytes, 8, 4);
        return switch (brand) {
            case "heic", "heix", "heim", "heis", "hevc", "hevx", "hevm", "hevs", "mif1", "msf1", "avif", "avis" -> true;
            default -> false;
        };
    }

    /** A short name of a known non-JPEG format, else {@code ""}. */
    static String describe(byte[] bytes) {
        if (bytes == null) {
            return "";
        }
        if (startsWith(bytes, new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'})) {
            return "PNG";
        }
        if (bytes.length >= 12 && ascii(bytes, 0, 4).equals("RIFF") && ascii(bytes, 8, 4).equals("WEBP")) {
            return "WebP";
        }
        if (startsWith(bytes, "GIF8".getBytes(StandardCharsets.US_ASCII))) {
            return "GIF";
        }
        if (startsWith(bytes, "BM".getBytes(StandardCharsets.US_ASCII))) {
            return "BMP";
        }
        if (startsWith(bytes, new byte[] {'I', 'I', 42, 0}) || startsWith(bytes, new byte[] {'M', 'M', 0, 42})) {
            return "TIFF";
        }
        if (startsWith(bytes, "%PDF".getBytes(StandardCharsets.US_ASCII))) {
            return "PDF";
        }
        if (bytes.length >= 12 && ascii(bytes, 4, 4).equals("ftyp")) {
            return "a video or other ISO media file";
        }
        return "";
    }

    private static boolean startsWith(byte[] bytes, byte[] prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (bytes[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static String ascii(byte[] bytes, int offset, int length) {
        return new String(bytes, offset, length, StandardCharsets.ISO_8859_1);
    }
}
