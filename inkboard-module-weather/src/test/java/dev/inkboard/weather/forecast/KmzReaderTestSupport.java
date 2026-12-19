package dev.inkboard.weather.forecast;

import dev.inkboard.weather.TestFixtures;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Helpers to build KMZ archives in tests. */
final class KmzReaderTestSupport {

    private KmzReaderTestSupport() {
    }

    /** The uncompressed KML of the Q246 fixture. */
    static byte[] fixtureKml() {
        try {
            return KmzReader.extractKml(TestFixtures.bytes(TestFixtures.KMZ_Q246));
        } catch (MosmixParseException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A zip archive with the given entries (in iteration order). */
    static byte[] zip(Map<String, byte[]> entries) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }
}
