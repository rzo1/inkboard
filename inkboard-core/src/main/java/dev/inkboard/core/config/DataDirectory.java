package dev.inkboard.core.config;

import jakarta.enterprise.context.ApplicationScoped;
import java.nio.file.Path;

/**
 * Injectable view of the data directory for application code (secret key file, caches, ...).
 * Same resolution as the DataSource, see {@link DataDir}.
 */
@ApplicationScoped
public class DataDirectory {

    private volatile Path path;

    /** Absolute path of the data directory; resolved once, the directory exists and is writable. */
    public Path path() {
        Path current = path;
        if (current == null) {
            current = DataDir.requireUsable(DataDir.resolve());
            path = current;
        }
        return current;
    }

    /** A file or directory below the data directory. */
    public Path resolve(String relative) {
        Path resolved = path().resolve(relative).normalize();
        if (!resolved.startsWith(path())) {
            throw new IllegalArgumentException("Not inside the data directory: " + relative);
        }
        return resolved;
    }
}
