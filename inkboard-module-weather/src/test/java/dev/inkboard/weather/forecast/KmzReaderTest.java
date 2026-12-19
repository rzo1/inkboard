package dev.inkboard.weather.forecast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.weather.TestFixtures;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class KmzReaderTest {

    @Test
    void extractsTheKmlOfTheFixture() throws MosmixParseException {
        byte[] kml = KmzReader.extractKml(TestFixtures.bytes(TestFixtures.KMZ_Q246));

        assertThat(new String(kml, 0, 60, StandardCharsets.ISO_8859_1)).startsWith("<?xml");
        assertThat(kml).hasSize(62_591);
    }

    @Test
    void skipsNonKmlEntries() throws MosmixParseException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("readme.txt", "hello".getBytes(StandardCharsets.UTF_8));
        entries.put("dir/DOC.KML", "<kml/>".getBytes(StandardCharsets.UTF_8));
        assertThat(KmzReader.extractKml(KmzReaderTestSupport.zip(entries))).asString().isEqualTo("<kml/>");
    }

    @Test
    void zipBombIsRejected() {
        // 64 MiB of zeros compress to about 64 KiB
        byte[] bomb = KmzReaderTestSupport.zip(Map.of("bomb.kml", new byte[64 * 1024 * 1024]));
        assertThat(bomb.length).isLessThan(1024 * 1024);

        assertThatThrownBy(() -> KmzReader.extractKml(bomb)).isInstanceOf(MosmixParseException.class)
                .hasMessageContaining("zip bomb");
    }

    @Test
    void bombInAnIgnoredEntryCountsTowardsTheLimit() {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("padding.bin", new byte[2000]);
        entries.put("doc.kml", new byte[10]);
        byte[] kmz = KmzReaderTestSupport.zip(entries);

        assertThatThrownBy(() -> KmzReader.extractKml(kmz, 1000, 8)).isInstanceOf(MosmixParseException.class);
        // both together fit in a larger budget
        assertThat(catchingExtract(kmz, 2010)).hasSize(10);
    }

    @Test
    void tooManyEntriesAreRejected() {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (int i = 0; i < 10; i++) {
            entries.put("f" + i + ".txt", new byte[1]);
        }
        entries.put("doc.kml", new byte[1]);

        assertThatThrownBy(() -> KmzReader.extractKml(KmzReaderTestSupport.zip(entries)))
                .isInstanceOf(MosmixParseException.class).hasMessageContaining("entries");
    }

    @Test
    void notAZipOrNoKmlIsRejected() {
        assertThatThrownBy(() -> KmzReader.extractKml("<html>error</html>".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(MosmixParseException.class);
        assertThatThrownBy(() -> KmzReader.extractKml(new byte[0])).isInstanceOf(MosmixParseException.class);
        assertThatThrownBy(() -> KmzReader.extractKml(KmzReaderTestSupport.zip(Map.of("a.txt", new byte[3]))))
                .isInstanceOf(MosmixParseException.class).hasMessageContaining("no .kml");
    }

    @Test
    void truncatedArchiveIsRejected() {
        byte[] kmz = TestFixtures.bytes(TestFixtures.KMZ_Q246);
        // cuts inside the local header or the compressed data
        for (int cut : new int[] {4, 30, 200, kmz.length / 2, kmz.length - 200}) {
            byte[] truncated = Arrays.copyOf(kmz, cut);
            assertThatThrownBy(() -> KmzReader.extractKml(truncated)).as("cut at %d", cut)
                    .isInstanceOf(MosmixParseException.class);
        }
    }

    @Test
    void archiveCutInTheCentralDirectoryNeverYieldsAPartialEntry() throws MosmixParseException {
        // the streaming reader does not need the central directory at the end; the entry itself is complete
        byte[] kmz = TestFixtures.bytes(TestFixtures.KMZ_Q246);
        byte[] kml = KmzReader.extractKml(Arrays.copyOf(kmz, kmz.length - 30));
        assertThat(kml).hasSize(62_591);
    }

    private static byte[] catchingExtract(byte[] kmz, long limit) {
        try {
            return KmzReader.extractKml(kmz, limit, 8);
        } catch (MosmixParseException e) {
            throw new AssertionError(e);
        }
    }
}
