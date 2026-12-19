package dev.inkboard.photo.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.photo.image.JpegHeader;
import dev.inkboard.photo.image.PhotoNormalizer;
import dev.inkboard.photo.image.PhotoRejectedException;
import java.io.ByteArrayOutputStream;
import org.junit.jupiter.api.Test;

/**
 * Adversary (photo JPEG-only, round 2): {@code JpegHeader.read} and {@code JpegHeader.structure} treat the byte pair
 * {@code FF 00} outside entropy-coded data as a marker segment with a length field and jump over it. libjpeg does
 * not: {@code next_marker} (jdmarker.c) discards {@code FF 00} and every following byte up to the next {@code FF} as
 * "extraneous data" (only a warning). So the bytes our guard skips are parsed by the decoder and vice versa.
 *
 * <p>The file below: {@code SOI, FF 00 <len>} (our parser jumps over {@code len}), the real frame header
 * {@code SOF0 8192 x 8192} (only libjpeg sees it), then an {@code APP15} segment whose payload holds a decoy
 * {@code SOF0 100 x 100} exactly where our jump lands (libjpeg skips the APP15 by its length). The guard reads
 * 100 x 100, computes subsampling 1 and passes the pixel limit; libjpeg decodes 67 MP at full resolution. With a
 * real 30 000 x 30 000 frame (or 65 500 x 65 500, libjpeg's limit) the same few-hundred-KB upload makes the server
 * allocate gigabytes of heap (OutOfMemoryError, an Error, not mapped to 4xx). Measured here: a 1.5 MB file with a
 * real 20 000 x 20 000 frame (400 MP, eight times the 50 MP limit, and beyond nothing else) is decoded at full
 * resolution in 2.5 s and stored as a 2400 x 2400 master; with 3 components that raster alone is 1.2 GB of heap,
 * against the documented 768 MB container. The same trick hides SOS segments (and SOF2) from the scan and
 * coefficient limits ({@link #hiddenScansAreCounted}).
 *
 * <p>Expected: the guard parses markers exactly as libjpeg does ({@code FF 00} / unknown bytes outside a segment are
 * not a segment: refuse the file, or skip like {@code next_marker}), so the frame header and scans it checks are
 * the ones the decoder uses.
 */
class JpegMarkerDesyncTest {

    private static final long MAX_BYTES = 25L * 1024 * 1024;
    private static final long MAX_PIXELS = 50_000_000L;

    @Test
    void theFrameHeaderTheGuardChecksIsTheOneTheDecoderUses() {
        byte[] jpeg = desynced(8192, 8192);
        JpegHeader header = JpegHeader.read(jpeg);
        PhotoNormalizer.Normalized result;
        try {
            result = PhotoNormalizer.normalize(jpeg, MAX_BYTES, MAX_PIXELS);
        } catch (PhotoRejectedException e) {
            return; // refused before decoding: fine
        }
        throw new AssertionError("An 8192 x 8192 (67 MP > 50 MP limit) JPEG was decoded at full resolution; the guard"
                + " read a decoy frame header of " + header.width() + " x " + header.height()
                + " and the stored master is " + result.width() + " x " + result.height()
                + " (source as seen by the guard: " + result.source().width() + " x " + result.source().height() + ")");
    }

    @Test
    void ff00OutsideEntropyDataIsNotAMarkerSegment() {
        // whatever the guard does with FF 00, it must not read a frame header libjpeg never sees
        byte[] jpeg = desynced(8192, 8192);
        boolean decoyRead;
        try {
            decoyRead = JpegHeader.read(jpeg).width() == 100;
        } catch (PhotoRejectedException e) {
            decoyRead = false;
        }
        assertThat(decoyRead).as("guard read the decoy SOF hidden in an APP15 payload").isFalse();
    }

    @Test
    void hiddenScansAreCounted() {
        // 64 x 64 progressive gray with a DC scan and 200 AC scans (201 > MAX_SCANS = 100); the scans are hidden
        // from JpegHeader.structure behind an FF 00 "segment" that lands on an EOI inside an APP15 payload
        byte[] plain = JpegScanBudgetTest.progressiveGray(64, 64, 200);
        int firstScan = indexOf(plain, (byte) 0xFF, (byte) 0xDA);
        byte[] scans = java.util.Arrays.copyOfRange(plain, firstScan, plain.length - 2);
        int jump = 2 + scans.length + 4;
        assertThat(jump).isLessThan(0xFF00);
        assertThat(jump & 0xFF).isNotEqualTo(0xFF);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(plain, 0, firstScan);
        o.writeBytes(new byte[] {(byte) 0xFF, 0x00, (byte) (jump >> 8), (byte) jump});
        o.writeBytes(scans);
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xEF, 0, 4, (byte) 0xFF, (byte) 0xD9});
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD9});
        byte[] jpeg = o.toByteArray();
        try {
            PhotoNormalizer.normalize(jpeg, MAX_BYTES, MAX_PIXELS);
        } catch (PhotoRejectedException e) {
            return; // refused: fine
        }
        throw new AssertionError("A JPEG with 201 scans (limit " + PhotoNormalizer.MAX_SCANS + ") was decoded; the "
                + "guard counted " + JpegHeader.structure(jpeg).scans() + " scans");
    }

    private static int indexOf(byte[] b, byte first, byte second) {
        for (int i = 2; i + 1 < b.length; i++) {
            if (b[i] == first && b[i + 1] == second) {
                return i;
            }
        }
        throw new IllegalArgumentException("not found");
    }

    /** SOI, FF 00 jump, real SOF0 w x h gray, APP15 with decoy SOF0 100 x 100, tables, one scan, EOI. */
    static byte[] desynced(int w, int h) {
        byte[] realSof = {(byte) 0xFF, (byte) 0xC0, 0, 11, 8, (byte) (h >> 8), (byte) h, (byte) (w >> 8), (byte) w,
            1, 1, 0x11, 0};
        byte[] decoy = {(byte) 0xFF, (byte) 0xC0, 0, 11, 8, 0, 100, 0, 100, 1, 1, 0x11, 0};
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8});
        // FF 00 Lhi Llo: our parser skips 2 + L bytes from here; libjpeg discards up to the next FF
        // after this 4-byte "segment": realSof (13) + APP15 marker+length (4) -> land on the decoy
        int jump = 2 + realSof.length + 4; // length field counts itself (2) plus the skipped bytes
        o.writeBytes(new byte[] {(byte) 0xFF, 0x00, (byte) (jump >> 8), (byte) jump});
        o.writeBytes(realSof);
        int app15Length = 2 + decoy.length;
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xEF, (byte) (app15Length >> 8), (byte) app15Length});
        o.writeBytes(decoy);
        // DQT, one-symbol DHTs (DC "0" -> diff 0, AC "0" -> EOB)
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xDB, 0, 67, 0});
        for (int i = 0; i < 64; i++) {
            o.write(1);
        }
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xC4, 0, 20, 0x00, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0});
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xC4, 0, 20, 0x10, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0});
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xDA, 0, 8, 1, 1, 0, 0, 63, 0});
        long bits = (long) ((w + 7) / 8) * ((h + 7) / 8) * 2;
        o.writeBytes(new byte[(int) (bits / 8)]);
        if (bits % 8 != 0) {
            o.write(0xFF >> (int) (bits % 8));
        }
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD9});
        return o.toByteArray();
    }
}
