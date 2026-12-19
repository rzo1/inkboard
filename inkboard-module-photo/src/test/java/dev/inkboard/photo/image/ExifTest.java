package dev.inkboard.photo.image;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.photo.Fixtures;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ExifTest {

    @Test
    void orientationAndDateTakenOfJpegFixtures() {
        Exif six = Exif.read(Fixtures.bytes("orient6-gps.jpg"));
        assertThat(six.orientation()).isEqualTo(6);
        assertThat(six.taken()).contains(LocalDateTime.of(2025, 8, 15, 14, 30));
        Exif eight = Exif.read(Fixtures.bytes("orient8.jpg"));
        assertThat(eight.orientation()).isEqualTo(8);
        assertThat(eight.taken()).contains(LocalDateTime.of(2024, 12, 24, 18, 0));
        assertThat(Exif.read(Fixtures.bytes("plain.jpg"))).isEqualTo(Exif.NONE);
    }

    /** Little-endian TIFF ("II", as most phones write it) with DateTimeOriginal in the Exif IFD. */
    static byte[] tiffLittleEndian(int orientation, String original) {
        ByteBuffer b = ByteBuffer.allocate(200).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 'I').put((byte) 'I').putShort((short) 42).putInt(8);
        // IFD0 at 8: 2 entries
        b.putShort((short) 2);
        b.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0);
        b.putShort((short) 0x8769).putShort((short) 4).putInt(1).putInt(38);
        b.putInt(0);
        // Exif IFD at 38: 1 entry, ASCII of 20 bytes at 56
        b.position(38);
        b.putShort((short) 1);
        b.putShort((short) 0x9003).putShort((short) 2).putInt(20).putInt(56);
        b.putInt(0);
        b.position(56);
        b.put((original + "\0").getBytes(StandardCharsets.US_ASCII));
        return Arrays.copyOf(b.array(), 76);
    }

    @Test
    void littleEndianTiffIsRead() {
        byte[] tiff = tiffLittleEndian(8, "2023:05:01 07:08:09");
        Exif exif = Exif.parseTiff(tiff, 0, tiff.length);
        assertThat(exif.orientation()).isEqualTo(8);
        assertThat(exif.taken()).contains(LocalDateTime.of(2023, 5, 1, 7, 8, 9));
    }

    @Test
    void malformedOrTruncatedMetadataIsNoExifAndNeverThrows() {
        byte[] jpeg = Fixtures.bytes("orient6-gps.jpg");
        for (int cut = 0; cut < 400; cut += 7) {
            byte[] truncated = Arrays.copyOf(jpeg, cut);
            assertThat(Exif.read(truncated).orientation()).isBetween(1, 8);
        }
        Random random = new Random(7);
        for (int i = 0; i < 200; i++) {
            byte[] noise = new byte[64 + random.nextInt(200)];
            random.nextBytes(noise);
            noise[0] = 'M';
            noise[1] = 'M';
            assertThat(Exif.parseTiff(noise, 0, noise.length).orientation()).isBetween(1, 8);
        }
        // an invalid orientation value counts as upright
        assertThat(new Exif(42, null)).isEqualTo(Exif.NONE);
        assertThat(Exif.parseDate("0000:00:00 00:00:00")).isEmpty();
    }
}
