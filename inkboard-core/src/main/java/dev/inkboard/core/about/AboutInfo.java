package dev.inkboard.core.about;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

/**
 * What the "Über" page of the admin UI shows: the Inkboard version (from {@code build.properties}, filtered by Maven)
 * and the license texts that ship with the application (copied from the repository root into the core's classpath
 * by {@code inkboard-core/pom.xml}). Pure, no CDI: {@link AboutResource} uses it.
 */
public final class AboutInfo {

    /** Unknown version (a build without the filtered resource, e.g. an IDE run). */
    public static final String UNKNOWN = "unknown";

    /** License documents by their id in the URL ({@code /api/admin/about/licenses/{id}}) to their classpath name. */
    public static final Map<String, String> DOCUMENTS = Map.of(
            "third-party", "THIRD_PARTY.md",
            "license", "LICENSE",
            "notice", "NOTICE");

    private static final String BASE = "/dev/inkboard/core/about/";

    private AboutInfo() {
    }

    /** The version of this build, or {@link #UNKNOWN}. */
    public static String version() {
        try (InputStream in = AboutInfo.class.getResourceAsStream(BASE + "build.properties")) {
            if (in == null) {
                return UNKNOWN;
            }
            Properties properties = new Properties();
            properties.load(in);
            String version = properties.getProperty("version", "").strip();
            // an unfiltered copy still contains the placeholder
            return version.isEmpty() || version.contains("${") ? UNKNOWN : version;
        } catch (IOException e) {
            return UNKNOWN;
        }
    }

    /** The text of a license document ({@link #DOCUMENTS} id), empty for an unknown id or a missing file. */
    public static Optional<String> document(String id) {
        String name = id == null ? null : DOCUMENTS.get(id);
        if (name == null) {
            return Optional.empty();
        }
        try (InputStream in = AboutInfo.class.getResourceAsStream(BASE + "legal/" + name)) {
            return in == null ? Optional.empty() : Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
