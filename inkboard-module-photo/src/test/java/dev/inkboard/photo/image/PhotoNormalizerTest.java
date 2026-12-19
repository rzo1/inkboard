package dev.inkboard.photo.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.photo.Fixtures;
import dev.inkboard.photo.image.PhotoRejectedException.Reason;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.WritableRaster;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

class PhotoNormalizerTest {

    private static final long MB = 1024 * 1024;
    private static final long MP = 1_000_000;

    private static PhotoNormalizer.Normalized normalize(String fixture) {
        return PhotoNormalizer.normalize(Fixtures.bytes(fixture), 25 * MB, 50 * MP);
    }

    private static int brightness(BufferedImage image, int x, int y) {
        Color c = new Color(image.getRGB(x, y));
        return (c.getRed() + c.getGreen() + c.getBlue()) / 3;
    }

    @Test
    void orientation6TurnsThePictureClockwise() {
        PhotoNormalizer.Normalized photo = normalize("orient6-gps.jpg");
        BufferedImage master = Fixtures.decode(photo.master());
        // stored 400 x 200 with the black block top left; shown upright 200 x 400 with the block top right
        assertThat(photo.width()).isEqualTo(200);
        assertThat(photo.height()).isEqualTo(400);
        assertThat(master.getWidth()).isEqualTo(200);
        assertThat(master.getHeight()).isEqualTo(400);
        assertThat(brightness(master, 150, 50)).isLessThan(40);
        assertThat(brightness(master, 50, 50)).isGreaterThan(150);
        assertThat(brightness(master, 150, 350)).isGreaterThan(150);
        assertThat(photo.takenOn()).contains(LocalDate.of(2025, 8, 15));
        assertThat(photo.source().width()).isEqualTo(400);
        assertThat(photo.source().progressive()).isFalse();
    }

    @Test
    void orientation8TurnsThePictureCounterClockwise() {
        PhotoNormalizer.Normalized photo = normalize("orient8.jpg");
        BufferedImage master = Fixtures.decode(photo.master());
        assertThat(master.getWidth()).isEqualTo(200);
        assertThat(master.getHeight()).isEqualTo(400);
        // block bottom left
        assertThat(brightness(master, 50, 350)).isLessThan(40);
        assertThat(brightness(master, 150, 50)).isGreaterThan(150);
        assertThat(photo.takenOn()).contains(LocalDate.of(2024, 12, 24));
    }

    @Test
    void allMetadataIncludingGpsIsStripped() {
        byte[] upload = Fixtures.bytes("orient6-gps.jpg");
        assertThat(new String(upload, StandardCharsets.ISO_8859_1)).contains("Exif", "Inkboard Test", "Fixture Cam");

        PhotoNormalizer.Normalized photo = PhotoNormalizer.normalize(upload, 25 * MB, 50 * MP);
        for (byte[] stored : new byte[][] {photo.master(), photo.thumb()}) {
            String text = new String(stored, StandardCharsets.ISO_8859_1);
            assertThat(text).doesNotContain("Exif", "Inkboard Test", "Fixture Cam", "GPS", "2025:08:15");
            assertThat(Exif.read(stored)).isEqualTo(Exif.NONE);
            // only JFIF (APP0), tables and the frame header: no APP1 (EXIF/XMP), APP2 (ICC), APP13 (IPTC), comments
            assertThat(segments(stored)).as("JPEG segments before the scan")
                    .allMatch(marker -> marker == 0xE0 || marker == 0xDB || marker == 0xC0 || marker == 0xC4
                            || marker == 0xDD)
                    .contains(0xE0, 0xC0);
        }
    }

    /** Markers of the segments before the first scan (APPn, DQT, SOF, DHT, ...). */
    private static Integer[] segments(byte[] jpeg) {
        Integer[] markers = new Integer[64];
        int count = 0;
        int pos = 2;
        while (pos + 4 <= jpeg.length) {
            int marker = jpeg[pos + 1] & 0xFF;
            if (marker == 0xDA) {
                break;
            }
            markers[count++] = marker;
            pos += 2 + (((jpeg[pos + 2] & 0xFF) << 8) | (jpeg[pos + 3] & 0xFF));
        }
        return Arrays.copyOf(markers, count);
    }

    /** Left half red, right half white, black block top left (the fixtures of make_fixtures.py). */
    private static void assertRedWhiteBlack(PhotoNormalizer.Normalized photo, boolean color) {
        BufferedImage master = Fixtures.decode(photo.master());
        assertThat(master.getWidth()).isEqualTo(320);
        assertThat(master.getHeight()).isEqualTo(240);
        assertThat(brightness(master, 20, 20)).isLessThan(30);
        assertThat(brightness(master, 250, 150)).isGreaterThan(235);
        Color left = new Color(master.getRGB(100, 150));
        if (color) {
            assertThat(left.getRed()).isGreaterThan(180);
            assertThat(left.getGreen()).isLessThan(70);
            assertThat(left.getBlue()).isLessThan(70);
        } else {
            assertThat(Math.abs(left.getRed() - left.getBlue())).isLessThan(4);
            assertThat(left.getRed()).isBetween(40, 100);
        }
    }

    @Test
    void cmykAndYcckJpegsAreConvertedToSrgb() {
        PhotoNormalizer.Normalized cmyk = normalize("cmyk.jpg");
        assertThat(cmyk.source().components()).isEqualTo(4);
        assertRedWhiteBlack(cmyk, true);
        assertRedWhiteBlack(normalize("ycck.jpg"), true);
    }

    @Test
    void grayAndProgressiveJpegsWork() {
        assertRedWhiteBlack(normalize("gray.jpg"), false);
        PhotoNormalizer.Normalized progressive = normalize("progressive.jpg");
        assertThat(progressive.source().progressive()).isTrue();
        assertRedWhiteBlack(progressive, true);
    }

    @Test
    void aDecompressionBombIsRefusedFromItsFrameHeader() {
        long started = System.nanoTime();
        assertThatThrownBy(() -> normalize("bomb.jpg"))
                .isInstanceOfSatisfying(PhotoRejectedException.class, e -> {
                    assertThat(e.reason()).isEqualTo(Reason.TOO_MANY_PIXELS);
                    assertThat(e.getMessage()).contains("60000 x 60000");
                });
        // nothing decoded: 3.6 gigapixels would take seconds and gigabytes
        assertThat(System.nanoTime() - started).isLessThan(2_000_000_000L);
    }

    @Test
    void aProgressiveJpegAboveItsOwnLimitIsRefusedBeforeDecoding() {
        // 6000 x 5000 = 30 MP 4:2:0: inside the configured 50 MP, above the progressive limit (90 MB coefficients)
        byte[] jpeg = Fixtures.bytes("progressive.jpg");
        int sof = JpegHeaderTest.sof(jpeg);
        jpeg[sof + 5] = (byte) (5000 >> 8);
        jpeg[sof + 6] = (byte) 5000;
        jpeg[sof + 7] = (byte) (6000 >> 8);
        jpeg[sof + 8] = (byte) 6000;
        assertThatThrownBy(() -> PhotoNormalizer.normalize(jpeg, 25 * MB, 50 * MP))
                .isInstanceOfSatisfying(PhotoRejectedException.class, e -> {
                    assertThat(e.reason()).isEqualTo(Reason.TOO_MANY_PIXELS);
                    assertThat(e.getMessage()).contains("progressive", "6000 x 5000", "about 27 megapixels");
                });
    }

    @Test
    void thePixelLimitIsConfigurable() {
        byte[] plain = Fixtures.bytes("plain.jpg"); // 640 x 480 = 0.3 MP
        assertThatThrownBy(() -> PhotoNormalizer.normalize(plain, 25 * MB, 300_000))
                .isInstanceOfSatisfying(PhotoRejectedException.class,
                        e -> assertThat(e.reason()).isEqualTo(Reason.TOO_MANY_PIXELS));
        assertThat(PhotoNormalizer.normalize(plain, 25 * MB, 310_000).width()).isEqualTo(640);
    }

    @Test
    void wrongContentEmptyAndOversizedUploadsAreRefused() {
        for (String other : new String[] {"rejected/not-an-image.txt", "rejected/alpha.png", "rejected/photo.webp",
                "rejected/anim.gif"}) {
            assertThatThrownBy(() -> normalize(other))
                    .isInstanceOfSatisfying(PhotoRejectedException.class,
                            e -> assertThat(e.reason()).isEqualTo(Reason.UNSUPPORTED_FORMAT));
        }
        assertThatThrownBy(() -> normalize("rejected/sample.heic"))
                .isInstanceOfSatisfying(PhotoRejectedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.HEIC));
        assertThatThrownBy(() -> PhotoNormalizer.normalize(new byte[0], MB, MP))
                .isInstanceOfSatisfying(PhotoRejectedException.class, e -> assertThat(e.reason()).isEqualTo(Reason.EMPTY));
        byte[] plain = Fixtures.bytes("plain.jpg");
        assertThatThrownBy(() -> PhotoNormalizer.normalize(plain, plain.length - 1, 50 * MP))
                .isInstanceOfSatisfying(PhotoRejectedException.class, e -> {
                    assertThat(e.reason()).isEqualTo(Reason.TOO_LARGE);
                    assertThat(e.reason().status()).isEqualTo(413);
                });
    }

    @Test
    void cutOffAndDamagedJpegsAreRefusedAsCorruptAndNeverThrowAnythingElse() {
        for (String name : new String[] {"plain.jpg", "progressive.jpg", "cmyk.jpg", "gray.jpg"}) {
            byte[] jpeg = Fixtures.bytes(name);
            for (int cut = 3; cut < jpeg.length - 1; cut += Math.max(1, jpeg.length / 53)) {
                byte[] truncated = Arrays.copyOf(jpeg, cut);
                assertThatThrownBy(() -> PhotoNormalizer.normalize(truncated, MB, 50 * MP))
                        .as("%s cut at %d", name, cut)
                        .isInstanceOfSatisfying(PhotoRejectedException.class,
                                e -> assertThat(e.reason()).isEqualTo(Reason.CORRUPT));
            }
        }
        // damaged entropy-coded data and tables: refused as corrupt, or decoded into something; nothing else
        Random random = new Random(11);
        byte[] plain = Fixtures.bytes("plain.jpg");
        for (int i = 0; i < 60; i++) {
            byte[] damaged = plain.clone();
            for (int n = 0; n < 1 + random.nextInt(20); n++) {
                damaged[2 + random.nextInt(damaged.length - 4)] = (byte) random.nextInt(256);
            }
            try {
                PhotoNormalizer.normalize(damaged, MB, 50 * MP);
            } catch (PhotoRejectedException e) {
                assertThat(e.reason()).isIn(Reason.CORRUPT, Reason.TOO_MANY_PIXELS, Reason.UNSUPPORTED_FORMAT);
            }
        }
    }

    @Test
    void largePicturesAreScaledToTheMasterSizeAndAThumbnailIsMade() {
        BufferedImage wide = new BufferedImage(3600, 1200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = wide.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 3600, 1200);
        g.setColor(Color.BLACK);
        g.fillRect(0, 0, 1800, 1200);
        g.dispose();
        PhotoNormalizer.Normalized photo = PhotoNormalizer.normalize(Fixtures.jpeg(wide), 25 * MB, 50 * MP);
        assertThat(photo.width()).isEqualTo(2400);
        assertThat(photo.height()).isEqualTo(800);
        BufferedImage thumb = Fixtures.decode(photo.thumb());
        assertThat(thumb.getWidth()).isEqualTo(480);
        assertThat(thumb.getHeight()).isEqualTo(160);
        BufferedImage master = Fixtures.decode(photo.master());
        assertThat(brightness(master, 600, 400)).isLessThan(10);
        assertThat(brightness(master, 1800, 400)).isGreaterThan(245);
    }

    @Test
    void theDecodeIsSubsampledToTheMasterSizeBudget() {
        assertThat(PhotoNormalizer.subsampling(4032, 3024)).isEqualTo(1);
        assertThat(PhotoNormalizer.subsampling(2000, 1500)).isEqualTo(1);
        assertThat(PhotoNormalizer.subsampling(6000, 4000)).isEqualTo(2);
        assertThat(PhotoNormalizer.subsampling(8064, 6048)).isEqualTo(3);
        for (int[] size : new int[][] {{4032, 3024}, {4799, 4799}, {4800, 3600}, {6000, 4000}, {8165, 6124},
                {9248, 6936}, {30_000, 1_600}, {1_600, 30_000}, {7071, 7071}, {2400, 2400}, {100, 50}}) {
            int factor = PhotoNormalizer.subsampling(size[0], size[1]);
            int w = Math.ceilDiv(size[0], factor);
            int h = Math.ceilDiv(size[1], factor);
            assertThat((long) w * h).as("%dx%d / %d", size[0], size[1], factor)
                    .isLessThanOrEqualTo(PhotoNormalizer.DECODE_BUDGET_PIXELS);
            assertThat(Math.max(w, h)).as("%dx%d / %d", size[0], size[1], factor)
                    .isLessThan(2 * PhotoNormalizer.MASTER_LONG_EDGE)
                    .isGreaterThanOrEqualTo(Math.min(Math.max(size[0], size[1]), PhotoNormalizer.MASTER_LONG_EDGE));
        }
    }

    @Test
    void largeBaselineAndProgressiveJpegsAreDecodedSubsampled() {
        // 23.5 MP: below the progressive limit, so both kinds are decoded
        BufferedImage big = new BufferedImage(5600, 4200, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = big.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 5600, 4200);
        g.setColor(Color.BLACK);
        g.fillRect(0, 0, 2800, 4200);
        g.dispose();
        for (boolean progressive : new boolean[] {false, true}) {
            byte[] jpeg = Fixtures.jpeg(big, 0.5f, progressive);
            JpegHeader header = JpegHeader.read(jpeg);
            assertThat(header.progressive()).isEqualTo(progressive);
            BufferedImage decoded = PhotoNormalizer.decode(jpeg, header);
            // factor 2: 2800 x 2100, never the 23.5 MP of the upload
            assertThat(decoded.getWidth()).isEqualTo(2800);
            assertThat(decoded.getHeight()).isEqualTo(2100);
            PhotoNormalizer.Normalized photo = PhotoNormalizer.normalize(jpeg, 25 * MB, 50 * MP);
            assertThat(photo.width()).isEqualTo(2400);
            assertThat(photo.height()).isEqualTo(1800);
            BufferedImage master = Fixtures.decode(photo.master());
            assertThat(brightness(master, 600, 900)).isLessThan(10);
            assertThat(brightness(master, 1800, 900)).isGreaterThan(245);
        }
    }

    @Test
    void picturesInAnotherColorSpaceAreConvertedToSrgb() {
        // linear-light RGB (an ICC color space other than sRGB): mid gray in linear light is about 188 in sRGB
        ColorSpace linear = ColorSpace.getInstance(ColorSpace.CS_LINEAR_RGB);
        ColorModel model = new ComponentColorModel(linear, false, false, java.awt.Transparency.OPAQUE,
                DataBuffer.TYPE_BYTE);
        WritableRaster raster = model.createCompatibleWritableRaster(10, 10);
        for (int y = 0; y < 10; y++) {
            for (int x = 0; x < 10; x++) {
                raster.setPixel(x, y, new int[] {128, 128, 128});
            }
        }
        BufferedImage image = new BufferedImage(model, raster, false, null);
        int[] row = new int[10];
        new SrgbRows(image).row(3, row);
        int value = row[5] & 0xFF;
        assertThat(value).isBetween(180, 196);

        // gray pictures keep their values (sRGB gray, as browsers show them)
        BufferedImage gray = new BufferedImage(4, 4, BufferedImage.TYPE_BYTE_GRAY);
        gray.getRaster().setSample(1, 1, 0, 100);
        int[] grayRow = new int[4];
        new SrgbRows(gray).row(1, grayRow);
        assertThat(grayRow[1]).isEqualTo(0x646464);
    }
}
