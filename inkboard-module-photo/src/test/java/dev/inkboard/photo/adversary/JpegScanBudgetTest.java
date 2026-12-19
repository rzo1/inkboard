package dev.inkboard.photo.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.photo.image.JpegHeader;
import dev.inkboard.photo.image.PhotoNormalizer;
import dev.inkboard.photo.image.PhotoRejectedException;
import dev.inkboard.photo.image.PhotoRejectedException.Reason;
import java.io.ByteArrayOutputStream;
import org.junit.jupiter.api.Test;

/**
 * Adversary (photo JPEG-only, round 1): the decode budget only looks at {@code SOF2} for the native coefficient
 * buffer, but libjpeg needs the whole-picture coefficient buffer whenever a file has <em>multiple scans</em>
 * ({@code jdinput.c}: {@code has_multiple_scans = comps_in_scan < num_components || progressive_mode}). A baseline
 * ({@code SOF0}) JPEG whose components come in separate (non-interleaved) scans is decoded exactly like a progressive
 * one, but passes as "baseline, subsampled while decoding".
 *
 * <p>Measured with the JDK's reader ({@code /usr/bin/time -l}, subsampling 3, -Xmx256m): 8000 x 6000, 3 components
 * 4:4:4, ~550 KB file: interleaved 93 MB max RSS, non-interleaved 412 MB max RSS (+~290 MB native, the computed
 * coefficient buffer is 288 MB). With the 50 MP default and CMYK ~400 MB, with the configurable 200 MP ~1.6 GB native:
 * the documented 768 MB container is OOM-killed by one small upload. The design and the README claim baseline JPEGs are
 * bounded by subsampling, which does not hold for these.
 *
 * <p>Second hole: the number of scans is unbounded (up to the 10 000 segments of {@code JpegHeader.complete}). Every
 * scan of a progressive JPEG walks all blocks of its component. Measured: a 6000 x 6000 gray progressive JPEG (72 MB
 * coefficients, inside the 80 MB limit) with 1 000 AC scans of pure EOB runs (130 KB file) decodes in 24 s; with
 * 9 990 scans (~1.3 MB) ~4 minutes of CPU, uninterruptible, holding the single upload slot (every other upload gets
 * 503 busy). Real progressive JPEGs have about 10 scans (libjpeg-turbo's tools cap scans for exactly this reason).
 */
class JpegScanBudgetTest {

    private static final long MAX_BYTES = 25L * 1024 * 1024;
    private static final long MAX_PIXELS = 50_000_000L;

    @Test
    void aBaselineJpegWithSeparateScansPerComponentGetsTheCoefficientBudgetLikeAProgressiveOne() {
        byte[] jpeg = baseline(8000, 6000, false);
        JpegHeader header = JpegHeader.read(jpeg);
        assertThat(header.progressive()).isFalse();
        assertThat(header.coefficientBytes()).isGreaterThan(PhotoNormalizer.PROGRESSIVE_MAX_COEFFICIENT_BYTES);
        assertThat(jpeg.length).isLessThan(1_000_000);
        // refused from the header (before libjpeg allocates ~288 MB of native memory), like an SOF2 of that size
        assertThatThrownBy(() -> PhotoNormalizer.normalize(jpeg, MAX_BYTES, MAX_PIXELS))
                .isInstanceOfSatisfying(PhotoRejectedException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.TOO_MANY_PIXELS));
    }

    @Test
    void theSamePictureInterleavedIsAccepted() {
        // control: one interleaved scan is what the subsampling guarantee is about; 2400 x 1800 keeps the test fast
        byte[] jpeg = baseline(2400, 1800, true);
        assertThat(PhotoNormalizer.normalize(jpeg, MAX_BYTES, MAX_PIXELS).width()).isEqualTo(2400);
    }

    @Test
    void aProgressiveJpegWithAbsurdlyManyScansIsRefusedBeforeDecoding() {
        // 2000 x 2000 gray, a DC scan plus 1 000 AC scans of EOB runs: ~2-3 s of CPU here, scales with pixels x scans
        // (36 MP x 9 990 scans: minutes)
        byte[] jpeg = progressiveGray(2000, 2000, 1000);
        assertThat(JpegHeader.read(jpeg).progressive()).isTrue();
        assertThat(JpegHeader.complete(jpeg)).isTrue();
        long started = System.nanoTime();
        try {
            PhotoNormalizer.normalize(jpeg, MAX_BYTES, MAX_PIXELS);
        } catch (PhotoRejectedException e) {
            assertThat(e.reason().status()).isBetween(400, 499);
            return;
        }
        long ms = (System.nanoTime() - started) / 1_000_000;
        throw new AssertionError("A JPEG with 1001 scans was decoded (" + ms + " ms); the number of scans must be "
                + "limited before decoding, since the decode time grows with pixels x scans");
    }

    // ---- hand-made JPEGs: flat gray, every block DC 0 and EOB, with one-symbol Huffman tables ---------------

    private static void quantAndTables(ByteArrayOutputStream o, int dcSymbol, int acSymbol) {
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xDB, 0, 67, 0});
        for (int i = 0; i < 64; i++) {
            o.write(1);
        }
        // DC table 0 and AC table 0, one code each ("0", length 1)
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xC4, 0, 20, 0x00, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, (byte) dcSymbol});
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xC4, 0, 20, 0x10, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, (byte) acSymbol});
    }

    /** SOF0, 3 components 1x1; either one interleaved scan or one scan per component. */
    static byte[] baseline(int w, int h, boolean interleaved) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8});
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xC0, 0, 17, 8, (byte) (h >> 8), (byte) h, (byte) (w >> 8),
            (byte) w, 3, 1, 0x11, 0, 2, 0x11, 0, 3, 0x11, 0});
        quantAndTables(o, 0x00, 0x00);
        long blocks = (long) (w / 8) * (h / 8);
        if (interleaved) {
            o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xDA, 0, 12, 3, 1, 0, 2, 0, 3, 0, 0, 63, 0});
            zeroBits(o, blocks * 3 * 2);
        } else {
            for (int c = 1; c <= 3; c++) {
                o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xDA, 0, 8, 1, (byte) c, 0, 0, 63, 0});
                zeroBits(o, blocks * 2); // DC "0" + EOB "0" per block
            }
        }
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD9});
        return o.toByteArray();
    }

    /** SOF2 gray: a DC first scan, then {@code acScans} AC first scans (1..63) of maximal EOB runs. */
    static byte[] progressiveGray(int w, int h, int acScans) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8});
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xC2, 0, 11, 8, (byte) (h >> 8), (byte) h, (byte) (w >> 8),
            (byte) w, 1, 1, 0x11, 0});
        quantAndTables(o, 0x00, 0xE0); // AC symbol 0xE0: EOB run of 2^14 + 14 extra bits
        long blocks = (long) ((w + 7) / 8) * ((h + 7) / 8);
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xDA, 0, 8, 1, 1, 0x00, 0, 0, 0});
        zeroBits(o, blocks);
        int symbols = (int) ((blocks + 32766) / 32767);
        StringBuilder bits = new StringBuilder();
        for (int i = 0; i < symbols; i++) {
            bits.append('0').append("11111111111111"); // run 32767
        }
        while (bits.length() % 8 != 0) {
            bits.append('1');
        }
        ByteArrayOutputStream scan = new ByteArrayOutputStream();
        for (int i = 0; i < bits.length(); i += 8) {
            int v = Integer.parseInt(bits.substring(i, i + 8), 2);
            scan.write(v);
            if (v == 0xFF) {
                scan.write(0);
            }
        }
        byte[] data = scan.toByteArray();
        for (int s = 0; s < acScans; s++) {
            o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xDA, 0, 8, 1, 1, 0x00, 1, 63, 0});
            o.writeBytes(data);
        }
        o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD9});
        return o.toByteArray();
    }

    private static void zeroBits(ByteArrayOutputStream o, long bits) {
        o.writeBytes(new byte[(int) (bits / 8)]);
        if (bits % 8 != 0) {
            o.write(0xFF >> (int) (bits % 8)); // padding with 1 bits
        }
    }
}
