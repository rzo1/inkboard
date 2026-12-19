package dev.inkboard.app;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Values of the container's {@code conf/server.xml}, so the embedded test container uses the same settings. */
final class ServerXml {

    static final Path FILE = Path.of("src/main/tomee/conf/server.xml");

    private ServerXml() {
    }

    /** The {@code compressibleMimeType} attribute of the HTTP connector. */
    static String compressibleMimeTypes() {
        try {
            Matcher m = Pattern.compile("compressibleMimeType=\"([^\"]+)\"").matcher(Files.readString(FILE));
            if (!m.find()) {
                throw new IllegalStateException("no compressibleMimeType in " + FILE);
            }
            return m.group(1);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
