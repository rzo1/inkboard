package dev.inkboard.weather.forecast;

import dev.inkboard.weather.io.LimitedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Extracts the KML document from a KMZ (a zip archive) with zip-bomb limits: a maximum number of entries
 * and a maximum number of <i>decompressed</i> bytes over all entries read. Nothing is written to disk, so
 * entry names are irrelevant (no path traversal).
 */
public final class KmzReader {

    /** A single-station MOSMIX_L KML is about 350 KB; 32 MiB leaves plenty of room. */
    public static final long DEFAULT_MAX_DECOMPRESSED_BYTES = 32L * 1024 * 1024;
    /** MOSMIX KMZ files contain exactly one entry. */
    public static final int DEFAULT_MAX_ENTRIES = 8;

    private KmzReader() {
    }

    /** Extracts the first {@code *.kml} entry using the default limits. */
    public static byte[] extractKml(byte[] kmz) throws MosmixParseException {
        return extractKml(kmz, DEFAULT_MAX_DECOMPRESSED_BYTES, DEFAULT_MAX_ENTRIES);
    }

    /**
     * Extracts the first entry whose name ends with {@code .kml} (case-insensitive).
     *
     * @throws MosmixParseException if the archive is corrupt, has no KML entry, has too many entries or
     *                              decompresses to more than {@code maxDecompressedBytes}
     */
    public static byte[] extractKml(byte[] kmz, long maxDecompressedBytes, int maxEntries)
            throws MosmixParseException {
        long budget = maxDecompressedBytes;
        int entries = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(kmz))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > maxEntries) {
                    throw new MosmixParseException("KMZ has more than " + maxEntries + " entries");
                }
                LimitedInputStream limited = new LimitedInputStream(nonClosing(zip), budget, "KMZ content");
                if (!entry.isDirectory() && entry.getName().toLowerCase(Locale.ROOT).endsWith(".kml")) {
                    return limited.readAllBytes();
                }
                // other entries are read (and counted) but discarded, so that they cannot bypass the limit
                limited.transferTo(java.io.OutputStream.nullOutputStream());
                budget -= limited.count();
            }
        } catch (LimitedInputStream.LimitExceededException e) {
            throw new MosmixParseException("KMZ decompresses to more than " + maxDecompressedBytes
                    + " bytes (zip bomb guard)", e);
        } catch (MosmixParseException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new MosmixParseException("Corrupt KMZ archive: " + e, e);
        }
        throw new MosmixParseException(entries == 0 ? "KMZ is empty or not a zip archive" : "KMZ contains no .kml entry");
    }

    private static InputStream nonClosing(InputStream in) {
        return new java.io.FilterInputStream(in) {
            @Override
            public void close() {
                // the zip stream is closed by the caller
            }
        };
    }
}
