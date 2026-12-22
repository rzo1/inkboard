package dev.inkboard.core.db;

import dev.inkboard.core.config.BootstrapConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Function;

/**
 * The PostgreSQL connection settings: MicroProfile Config bootstrap values, resolved by
 * {@link BootstrapConfig} (system property first, then the environment variable; blank counts as unset).
 *
 * <ul>
 *   <li>{@value #URL} / {@code INKBOARD_DB_URL}: JDBC URL, default {@value #DEFAULT_URL}. Must start with
 *       {@code jdbc:postgresql://}.</li>
 *   <li>{@value #USER} / {@code INKBOARD_DB_USER}: default {@value #DEFAULT_USER}.</li>
 *   <li>{@value #PASSWORD} / {@code INKBOARD_DB_PASSWORD}, or {@value #PASSWORD_FILE} /
 *       {@code INKBOARD_DB_PASSWORD_FILE} (Docker secrets): the file's content without the trailing line
 *       break. Setting both is refused (which one should win is not obvious). Neither: no password (for
 *       {@code trust} authentication).</li>
 * </ul>
 *
 * @param url      JDBC URL as configured
 * @param user     user name
 * @param password password, empty if none
 */
public record DatabaseConfig(String url, String user, String password) {

    public static final String URL = "inkboard.db.url";
    public static final String USER = "inkboard.db.user";
    public static final String PASSWORD = "inkboard.db.password";
    public static final String PASSWORD_FILE = "inkboard.db.password.file";

    public static final String DEFAULT_URL = "jdbc:postgresql://localhost:5432/inkboard";
    public static final String DEFAULT_USER = "inkboard";

    private static final String PREFIX = "jdbc:postgresql://";

    /** From MicroProfile Config. @throws DatabaseConfigException with a message that names the setting */
    public static DatabaseConfig resolve() {
        return resolve(BootstrapConfig::value);
    }

    static DatabaseConfig resolve(Function<String, Optional<String>> lookup) {
        String url = lookup.apply(URL).orElse(DEFAULT_URL);
        if (!url.startsWith(PREFIX) || url.length() == PREFIX.length()) {
            throw new DatabaseConfigException("The database URL (" + env(URL) + ") must be a PostgreSQL JDBC URL"
                    + " such as " + DEFAULT_URL + "; got a value starting with '"
                    + url.substring(0, Math.min(url.length(), PREFIX.length())) + "'");
        }
        String user = lookup.apply(USER).orElse(DEFAULT_USER);
        Optional<String> password = lookup.apply(PASSWORD);
        Optional<String> file = lookup.apply(PASSWORD_FILE);
        if (password.isPresent() && file.isPresent()) {
            throw new DatabaseConfigException("Set either " + env(PASSWORD) + " or " + env(PASSWORD_FILE)
                    + ", not both");
        }
        return new DatabaseConfig(url, user, file.map(DatabaseConfig::readPasswordFile).or(() -> password).orElse(""));
    }

    private static String readPasswordFile(String file) {
        try {
            String content = Files.readString(Path.of(file), StandardCharsets.UTF_8);
            // like the official images' *_FILE variables: the trailing line break of "echo pw > file" is not part
            if (content.endsWith("\n")) {
                content = content.substring(0, content.length() - 1);
            }
            if (content.endsWith("\r")) {
                content = content.substring(0, content.length() - 1);
            }
            return content;
        } catch (IOException | InvalidPathException | SecurityException e) {
            // the path, owner and mode are not secret, the content is never shown
            String hint = e instanceof java.nio.file.AccessDeniedException
                    ? " (permission denied). Make it readable for this process, e.g. on the host: chown 568:568 <file>"
                            + " && chmod 400 <file> (see README.md, \"Quick start\")"
                    : "";
            throw new DatabaseConfigException("The database password file (" + env(PASSWORD_FILE) + " = '" + file
                    + "') cannot be read: " + e.getClass().getSimpleName() + hint + "; " + describeAccess(file), e);
        }
    }

    /** "process uid=568 gid=568; file owner uid=0 gid=0 mode=rw-------" as far as the platform tells. */
    static String describeAccess(String file) {
        try {
            return dev.inkboard.core.config.FileAccess.describe(Path.of(file), "file");
        } catch (InvalidPathException e) {
            return "process " + dev.inkboard.core.config.FileAccess.processIds() + "; file owner/mode unknown";
        }
    }

    private static String env(String property) {
        return BootstrapConfig.environmentName(property);
    }

    /** Never prints the password. */
    @Override
    public String toString() {
        return "DatabaseConfig[url=" + url + ", user=" + user + ", password=" + (password.isEmpty() ? "none" : "***")
                + "]";
    }
}
