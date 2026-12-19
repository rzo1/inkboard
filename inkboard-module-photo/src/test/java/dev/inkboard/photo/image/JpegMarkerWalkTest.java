package dev.inkboard.photo.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.photo.Fixtures;
import dev.inkboard.photo.image.PhotoRejectedException.Reason;
import java.io.ByteArrayOutputStream;
import org.junit.jupiter.api.Test;

/**
 * The guard walks the markers the way the decoder chain does (TwelveMonkeys' segment stream up to the first scan,
 * libjpeg after it), so the frame header and scans it limits are the ones that get decoded.
 */
class JpegMarkerWalkTest {

    private static final long MAX_BYTES = 25L * 1024 * 1024;
    private static final long MAX_PIXELS = 50_000_000L;

    @Test
    void extraneousBytesAndMarkersBeforeTheFrameAreSkippedLikeTheDecoderSkipsThem() {
        byte[] plain = Fixtures.bytes("plain.jpg");
        // garbage, a restart marker and FF 00 with fake "length" fields pointing at a decoy frame header in an APP15
        for (int marker : new int[] {0x00, 0xD0, 0x37}) {
            byte[] decoy = {(byte) 0xFF, (byte) 0xC0, 0, 11, 8, 0, 100, 0, 100, 1, 1, 0x11, 0};
            int first = 4 + (((plain[4] & 0xFF) << 8) | (plain[5] & 0xFF)); // after SOI and the first segment
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(plain, 0, first);
            o.writeBytes(new byte[] {0x12, 0x34, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) marker, 0, 6});
            o.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xEF, 0, (byte) (2 + decoy.length)});
            o.writeBytes(decoy);
            o.write(plain, first, plain.length - first);
            byte[] jpeg = o.toByteArray();

            JpegHeader header = JpegHeader.read(jpeg);
            assertThat(header.width()).as("FF %02X", marker).isEqualTo(640);
            assertThat(header.height()).isEqualTo(480);
            assertThat(JpegHeader.structure(jpeg).complete()).isTrue();
            PhotoNormalizer.Normalized result = PhotoNormalizer.normalize(jpeg, MAX_BYTES, MAX_PIXELS);
            assertThat(result.width()).isEqualTo(640);
        }
    }

    @Test
    void markersTheDecodersReadDifferentlyAreRefused() {
        byte[] plain = Fixtures.bytes("plain.jpg");
        // TEM: a segment for TwelveMonkeys, standalone for libjpeg; SOI twice; DNL, DHP, EXP, JPEG-LS before a scan
        for (int marker : new int[] {0x01, 0xD8, 0xDC, 0xDE, 0xDF, 0xF7, 0xF8}) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(plain, 0, 2);
            o.writeBytes(new byte[] {(byte) 0xFF, (byte) marker, 0, 2});
            o.write(plain, 2, plain.length - 2);
            assertThatThrownBy(() -> JpegHeader.read(o.toByteArray())).as("FF %02X", marker)
                    .isInstanceOfSatisfying(PhotoRejectedException.class,
                            e -> assertThat(e.reason()).isEqualTo(Reason.CORRUPT));
        }
    }

    @Test
    void anUnknownMarkerAfterTheFirstScanIsRefused() {
        byte[] plain = Fixtures.bytes("progressive.jpg");
        int secondScan = -1;
        int seen = 0;
        for (int i = 2; i + 1 < plain.length; i++) {
            if ((plain[i] & 0xFF) == 0xFF && (plain[i + 1] & 0xFF) == 0xDA && ++seen == 2) {
                secondScan = i;
                break;
            }
        }
        assertThat(secondScan).isPositive();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(plain, 0, secondScan);
        o.writeBytes(new byte[] {(byte) 0xFF, 0x37, 0, 2});
        o.write(plain, secondScan, plain.length - secondScan);
        assertThatThrownBy(() -> JpegHeader.structure(o.toByteArray()))
                .isInstanceOf(PhotoRejectedException.class);
    }

    @Test
    void aDecoderThatReadsAnotherFrameSizeThanTheGuardIsRefused() {
        byte[] plain = Fixtures.bytes("plain.jpg");
        JpegHeader real = JpegHeader.read(plain);
        JpegHeader other = new JpegHeader(100, 100, real.components(), false, real.coefficientBytes());
        assertThatThrownBy(() -> PhotoNormalizer.decode(plain, other))
                .isInstanceOfSatisfying(PhotoRejectedException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.CORRUPT));
        assertThat(PhotoNormalizer.decode(plain, real).getWidth()).isEqualTo(640);
    }
}
