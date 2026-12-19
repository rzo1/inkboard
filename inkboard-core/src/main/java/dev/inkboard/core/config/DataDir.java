package dev.inkboard.core.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Function;

/**
 * The one place that decides where Inkboard keeps its files (secret key file, weather cache, module
 * files). The database is PostgreSQL ({@code INKBOARD_DB_URL}), not a file in this directory.
 *
 * <p>The value is the MicroProfile Config property {@value #PROPERTY}; a blank value counts as not
 * set at that level (see {@link BootstrapConfig}). With the standard config sources that means, in
 * this order:
 * <ol>
 *   <li>system property {@code inkboard.data.dir},</li>
 *   <li>environment variable {@code INKBOARD_DATA_DIR},</li>
 *   <li>the default {@value #DEFAULT}.</li>
 * </ol>
 *
 * <p>Both users of the directory go through this class, so they cannot disagree: the container
 * DataSource (via {@code dev.inkboard.core.db.DataSourceProperties}, the properties provider named
 * in {@code WEB-INF/resources.xml}) and application code (via {@link DataDirectory}).
 */
public final class DataDir {

    /** MicroProfile Config key; as a system property it is used literally. */
    public static final String PROPERTY = "inkboard.data.dir";

    /** Environment variable that MicroProfile Config maps to {@link #PROPERTY}. */
    public static final String ENV_VARIABLE = "INKBOARD_DATA_DIR";

    /** Used when neither the system property nor the environment variable is set. */
    public static final String DEFAULT = "/data";

    private DataDir() {
    }

    /**
     * The configured data directory as an absolute, normalized path. Does not touch the file system.
     *
     * @throws DataDirException if the configured value is not a valid path or contains a semicolon
     */
    public static Path resolve() {
        return resolve(BootstrapConfig::value);
    }

    /** Resolution rule on top of any property lookup (the lookup decides the precedence of sources). */
    static Path resolve(Function<String, Optional<String>> lookup) {
        String configured = lookup.apply(PROPERTY)
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .orElse(DEFAULT);
        if (configured.indexOf(';') >= 0) {
            // Refused since M0 (then the H2 JDBC URL would have been split at the ';'). Kept after the switch to
            // PostgreSQL: the path also ends up in Java options and class paths, where ';' is a separator.
            throw new DataDirException(describe(configured) + " contains a semicolon (';'), which Inkboard does"
                    + " not accept in the data directory path. " + HINT);
        }
        try {
            return Path.of(configured).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            throw new DataDirException(describe(configured) + " is not a valid path: " + e.getReason() + ". "
                    + HINT, e);
        }
    }

    /**
     * Creates the directory if needed and checks that the process can write to it.
     *
     * @return {@code dir}
     * @throws DataDirException with a message that names the setting, if the directory cannot be used
     */
    public static Path requireUsable(Path dir) {
        try {
            Files.createDirectories(dir);
        } catch (IOException | SecurityException e) {
            throw new DataDirException(describe(dir.toString()) + " cannot be created ("
                    + e.getClass().getSimpleName() + ": " + e.getMessage() + "); "
                    + FileAccess.describe(dir, "directory") + ". " + OWNER_HINT + HINT, e);
        }
        if (!Files.isDirectory(dir) || !Files.isWritable(dir)) {
            throw new DataDirException(describe(dir.toString()) + " is not a writable directory; "
                    + FileAccess.describe(dir, "directory") + ". " + OWNER_HINT + HINT);
        }
        return dir;
    }

    /** For the container: the data directory is usually a host path (TrueNAS dataset) owned by someone else. */
    private static final String OWNER_HINT = "If it is a host path mounted into the container (e.g. a TrueNAS"
            + " dataset), make it writable for this process, e.g. on the host: chown 568:568 <host path> (see README"
            + " \"Docker compose\"). ";

    private static final String HINT = "Set the environment variable " + ENV_VARIABLE
            + " (or the system property " + PROPERTY + ") to a directory the server may write to; the default is "
            + DEFAULT + ".";

    private static String describe(String value) {
        return "Inkboard data directory '" + value + "'";
    }
}
