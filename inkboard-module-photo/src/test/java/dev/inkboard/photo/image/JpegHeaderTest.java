package dev.inkboard.photo.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.photo.Fixtures;
import dev.inkboard.photo.image.PhotoRejectedException.Reason;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Sniffing (JPEG only, from the bytes) and the frame header, read without decoding. */
class JpegHeaderTest {

    @Test
    void theFrameHeaderIsReadFromTheBytes() {
        assertHeader("orient6-gps.jpg", 400, 200, 3, false);
        assertHeader("plain.jpg", 640, 480, 3, false);
        assertHeader("gray.jpg", 320, 240, 1, false);
        assertHeader("cmyk.jpg", 320, 240, 4, false);
        assertHeader("ycck.jpg", 320, 240, 4, false);
        assertHeader("progressive.jpg", 320, 240, 3, true);
        assertThat(JpegHeader.read(Fixtures.bytes("bomb.jpg")).pixels()).isEqualTo(3_600_000_000L);
    }

    @Test
    void pngWebpGifTextAndPdfAreRefusedAsNotJpegWhateverTheyAreCalled() {
        for (String[] rejected : new String[][] {{"rejected/alpha.png", "PNG"}, {"rejected/photo.webp", "WebP"},
                {"rejected/anim.gif", "GIF"}}) {
            assertThatThrownBy(() -> JpegHeader.read(Fixtures.bytes(rejected[0])))
                    .isInstanceOfSatisfying(PhotoRejectedException.class, e -> {
                        assertThat(e.reason()).isEqualTo(Reason.UNSUPPORTED_FORMAT);
                        assertThat(e.reason().status()).isEqualTo(415);
                        assertThat(e.getMessage()).contains("Only JPEG", rejected[1], "Most Compatible");
                    });
        }
        assertThatThrownBy(() -> JpegHeader.read(Fixtures.bytes("rejected/not-an-image.txt")))
                .isInstanceOfSatisfying(PhotoRejectedException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.UNSUPPORTED_FORMAT));
        assertThatThrownBy(() -> JpegHeader.read("%PDF-1.7".getBytes(StandardCharsets.US_ASCII)))
                .hasMessageContaining("PDF");
        // a JPEG start alone is not enough
        assertThatThrownBy(() -> JpegHeader.read(new byte[] {(byte) 0xFF, (byte) 0xD8}))
                .isInstanceOfSatisfying(PhotoRejectedException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.UNSUPPORTED_FORMAT));
    }

    @Test
    void heicIsRefusedWithAHintHowToGetAJpeg() {
        assertThatThrownBy(() -> JpegHeader.read(Fixtures.bytes("rejected/sample.heic")))
                .isInstanceOfSatisfying(PhotoRejectedException.class, e -> {
                    assertThat(e.reason()).isEqualTo(Reason.HEIC);
                    assertThat(e.reason().status()).isEqualTo(415);
                    assertThat(e.getMessage()).contains("HEIC", "JPEG", "Most Compatible", "Safari");
                });
    }

    @Test
    void aJpegWithoutUsableFrameHeaderIsCorrupt() {
        byte[] plain = Fixtures.bytes("plain.jpg");
        // cut before the frame header
        assertThatThrownBy(() -> JpegHeader.read(Arrays.copyOf(plain, 30)))
                .isInstanceOfSatisfying(PhotoRejectedException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.CORRUPT));
        // a height of 0 (defined later by DNL)
        byte[] noHeight = plain.clone();
        int sof = sof(noHeight);
        noHeight[sof + 5] = 0;
        noHeight[sof + 6] = 0;
        assertThatThrownBy(() -> JpegHeader.read(noHeight))
                .isInstanceOfSatisfying(PhotoRejectedException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.CORRUPT));
        // arithmetic coding (SOF9) and 12-bit samples
        byte[] arithmetic = plain.clone();
        arithmetic[sof + 1] = (byte) 0xC9;
        assertThatThrownBy(() -> JpegHeader.read(arithmetic)).hasMessageContaining("SOF9");
        byte[] twelveBit = plain.clone();
        twelveBit[sof + 4] = 12;
        assertThatThrownBy(() -> JpegHeader.read(twelveBit)).hasMessageContaining("12 bits");
        // segments that are not segments
        byte[] garbage = plain.clone();
        garbage[2] = 0x12;
        assertThatThrownBy(() -> JpegHeader.read(garbage)).isInstanceOf(PhotoRejectedException.class);
    }

    @Test
    void aCutOffJpegIsNotComplete() {
        for (String name : new String[] {"plain.jpg", "progressive.jpg", "cmyk.jpg", "gray.jpg", "orient6-gps.jpg"}) {
            byte[] jpeg = Fixtures.bytes(name);
            assertThat(JpegHeader.complete(jpeg)).as(name).isTrue();
            for (int cut = 2; cut < jpeg.length - 1; cut += Math.max(1, jpeg.length / 97)) {
                assertThat(JpegHeader.complete(Arrays.copyOf(jpeg, cut))).as("%s cut at %d", name, cut).isFalse();
            }
            // bytes after the end marker (some phones append more) are fine
            byte[] trailing = Arrays.copyOf(jpeg, jpeg.length + 100);
            assertThat(JpegHeader.complete(trailing)).isTrue();
        }
    }

    @Test
    void theScansAreCounted() {
        // Pillow writes baseline JPEGs with one interleaved scan, progressive ones with several
        for (String name : new String[] {"plain.jpg", "cmyk.jpg", "gray.jpg", "orient6-gps.jpg"}) {
            JpegHeader.Structure structure = JpegHeader.structure(Fixtures.bytes(name));
            assertThat(structure.complete()).as(name).isTrue();
            assertThat(structure.scans()).as(name).isEqualTo(1);
            assertThat(structure.multiScan()).as(name).isFalse();
        }
        JpegHeader.Structure progressive = JpegHeader.structure(Fixtures.bytes("progressive.jpg"));
        assertThat(progressive.scans()).isBetween(2, PhotoNormalizer.MAX_SCANS);
        assertThat(progressive.multiScan()).isTrue();
        assertThat(JpegHeader.structure(Arrays.copyOf(Fixtures.bytes("plain.jpg"), 1000)).complete()).isFalse();
    }

    private static void assertHeader(String name, int width, int height, int components, boolean progressive) {
        JpegHeader header = JpegHeader.read(Fixtures.bytes(name));
        assertThat(header.width()).as(name).isEqualTo(width);
        assertThat(header.height()).as(name).isEqualTo(height);
        assertThat(header.components()).as(name).isEqualTo(components);
        assertThat(header.progressive()).as(name).isEqualTo(progressive);
    }

    @Test
    void theCoefficientMemoryFollowsTheChromaSampling() {
        // 640 x 480, 4:2:0 (Pillow's default): Y 80 x 60 blocks, Cb and Cr 40 x 30 blocks, 128 bytes per block
        assertThat(JpegHeader.read(Fixtures.bytes("plain.jpg")).coefficientBytes())
                .isEqualTo((80L * 60 + 2 * 40 * 30) * 128);
        // 320 x 240 gray: one component
        assertThat(JpegHeader.read(Fixtures.bytes("gray.jpg")).coefficientBytes()).isEqualTo(40L * 30 * 128);
        // 320 x 240 CMYK, no subsampling: four full components
        assertThat(JpegHeader.read(Fixtures.bytes("cmyk.jpg")).coefficientBytes()).isEqualTo(4L * 40 * 30 * 128);
    }

    /** Offset of the frame header marker ({@code FF C0/C2}). */
    static int sof(byte[] jpeg) {
        int pos = 2;
        while (true) {
            int marker = jpeg[pos + 1] & 0xFF;
            if (marker == 0xC0 || marker == 0xC2) {
                return pos;
            }
            pos += 2 + (((jpeg[pos + 2] & 0xFF) << 8) | (jpeg[pos + 3] & 0xFF));
        }
    }
}
