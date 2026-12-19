package dev.inkboard.photo.image;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * The two EXIF values the photo module uses: the orientation (to turn the pixels upright) and when the picture was
 * taken (suggested "date taken"). Read from the raw JPEG upload ({@code APP1 "Exif"}). Nothing else of the metadata is ever read or kept; the stored master is re-encoded from pixels
 * and carries no metadata at all (GPS, camera, ...).
 *
 * <p>Defensive: every offset is bounds-checked, at most {@value #MAX_ENTRIES} entries per directory are looked at,
 * and anything malformed simply yields "no EXIF" (orientation 1).
 *
 * @param orientation EXIF orientation 1..8 (1 = upright, 6 = turn 90° clockwise, 8 = turn 90° counter-clockwise)
 * @param taken       {@code DateTimeOriginal} (else {@code DateTime}) as local wall time, if present and valid
 */
public record Exif(int orientation, Optional<LocalDateTime> taken) {

    public static final Exif NONE = new Exif(1, Optional.empty());

    static final int MAX_ENTRIES = 512;
    private static final int TAG_ORIENTATION = 0x0112;
    private static final int TAG_DATE_TIME = 0x0132;
    private static final int TAG_EXIF_IFD = 0x8769;
    private static final int TAG_DATE_TIME_ORIGINAL = 0x9003;

    public Exif {
        if (orientation < 1 || orientation > 8) {
            orientation = 1;
        }
        taken = taken == null ? Optional.empty() : taken;
    }

    /** The EXIF data of a JPEG upload; {@link #NONE} if there is none or it is unreadable. */
    public static Exif read(byte[] jpeg) {
        try {
            return fromJpeg(jpeg);
        } catch (RuntimeException e) {
            return NONE;
        }
    }

    static Exif fromJpeg(byte[] b) {
        int pos = 2;
        while (pos + 4 <= b.length) {
            if ((b[pos] & 0xFF) != 0xFF) {
                return NONE;
            }
            int marker = b[pos + 1] & 0xFF;
            if (marker == 0xFF) {
                pos++; // fill byte
                continue;
            }
            if (marker == 0xD9 || marker == 0xDA) {
                return NONE; // end of image / start of scan: metadata comes before
            }
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                pos += 2;
                continue;
            }
            int length = u16(b, pos + 2, false);
            if (length < 2 || pos + 2 + length > b.length) {
                return NONE;
            }
            int payload = pos + 4;
            if (marker == 0xE1 && length >= 8 && "Exif\0\0".equals(ascii(b, payload, 6))) {
                return parseTiff(b, payload + 6, length - 8);
            }
            pos += 2 + length;
        }
        return NONE;
    }

    /** Parses a TIFF structure ({@code II*\0} or {@code MM\0*}) in {@code b[start, start + length)}. */
    static Exif parseTiff(byte[] b, int start, int length) {
        if (start < 0 || length < 8 || start + length > b.length) {
            return NONE;
        }
        Tiff tiff = new Tiff(b, start, length);
        String order = ascii(b, start, 2);
        if ("II".equals(order)) {
            tiff.little = true;
        } else if (!"MM".equals(order)) {
            return NONE;
        }
        if (tiff.u16(2) != 42) {
            return NONE;
        }
        long ifd0 = tiff.u32(4);
        int orientation = 1;
        String dateTime = null;
        String original = null;
        long exifIfd = -1;
        int entries = tiff.entryCount(ifd0);
        for (int i = 0; i < entries; i++) {
            int entry = (int) ifd0 + 2 + i * 12;
            int tag = tiff.u16(entry);
            if (tag == TAG_ORIENTATION) {
                orientation = tiff.u16(entry + 8);
            } else if (tag == TAG_DATE_TIME) {
                dateTime = tiff.ascii(entry);
            } else if (tag == TAG_EXIF_IFD) {
                exifIfd = tiff.u32(entry + 8);
            }
        }
        if (exifIfd > 0) {
            int count = tiff.entryCount(exifIfd);
            for (int i = 0; i < count; i++) {
                int entry = (int) exifIfd + 2 + i * 12;
                if (tiff.u16(entry) == TAG_DATE_TIME_ORIGINAL) {
                    original = tiff.ascii(entry);
                }
            }
        }
        Optional<LocalDateTime> taken = parseDate(original);
        if (taken.isEmpty()) {
            taken = parseDate(dateTime);
        }
        return new Exif(orientation, taken);
    }

    /** {@code "YYYY:MM:DD HH:MM:SS"}; anything else (including "0000:00:00 00:00:00") is empty. */
    static Optional<LocalDateTime> parseDate(String text) {
        if (text == null || text.length() < 19) {
            return Optional.empty();
        }
        try {
            int year = Integer.parseInt(text.substring(0, 4));
            int month = Integer.parseInt(text.substring(5, 7));
            int day = Integer.parseInt(text.substring(8, 10));
            int hour = Integer.parseInt(text.substring(11, 13));
            int minute = Integer.parseInt(text.substring(14, 16));
            int second = Integer.parseInt(text.substring(17, 19));
            if (year < 1900 || year > 2999) {
                return Optional.empty();
            }
            return Optional.of(LocalDateTime.of(year, month, day, Math.min(hour, 23), minute, Math.min(second, 59)));
        } catch (NumberFormatException | DateTimeException e) {
            return Optional.empty();
        }
    }

    /** Reads inside one TIFF block; offsets are relative to its start, every read is bounds-checked. */
    private static final class Tiff {
        private final byte[] b;
        private final int start;
        private final int length;
        boolean little;

        Tiff(byte[] b, int start, int length) {
            this.b = b;
            this.start = start;
            this.length = length;
        }

        void check(long offset, int size) {
            if (offset < 0 || offset + size > length) {
                throw new IndexOutOfBoundsException("TIFF offset out of range");
            }
        }

        int u16(long offset) {
            check(offset, 2);
            return Exif.u16(b, start + (int) offset, little);
        }

        long u32(long offset) {
            check(offset, 4);
            return Exif.u32(b, start + (int) offset, little);
        }

        int entryCount(long ifd) {
            int count = Math.min(u16(ifd), MAX_ENTRIES);
            check(ifd + 2, count * 12);
            return count;
        }

        /** An ASCII value of an entry (inline up to 4 bytes, else at its offset), without the trailing NULs. */
        String ascii(int entry) {
            if (u16(entry + 2) != 2) {
                return null;
            }
            long count = u32(entry + 4);
            if (count <= 0 || count > 64) {
                return null;
            }
            long offset = count <= 4 ? entry + 8 : u32(entry + 8);
            check(offset, (int) count);
            String text = new String(b, start + (int) offset, (int) count, StandardCharsets.US_ASCII);
            int nul = text.indexOf('\0');
            return nul >= 0 ? text.substring(0, nul) : text;
        }
    }

    static int u16(byte[] b, int pos, boolean little) {
        int b0 = b[pos] & 0xFF;
        int b1 = b[pos + 1] & 0xFF;
        return little ? (b1 << 8) | b0 : (b0 << 8) | b1;
    }

    static long u32(byte[] b, int pos, boolean little) {
        long v0 = b[pos] & 0xFF;
        long v1 = b[pos + 1] & 0xFF;
        long v2 = b[pos + 2] & 0xFF;
        long v3 = b[pos + 3] & 0xFF;
        return little ? (v3 << 24) | (v2 << 16) | (v1 << 8) | v0 : (v0 << 24) | (v1 << 16) | (v2 << 8) | v3;
    }

    private static String ascii(byte[] b, int pos, int length) {
        if (pos < 0 || pos + length > b.length) {
            return "";
        }
        return new String(b, pos, length, StandardCharsets.ISO_8859_1);
    }
}
