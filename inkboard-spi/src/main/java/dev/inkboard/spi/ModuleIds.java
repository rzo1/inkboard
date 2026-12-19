package dev.inkboard.spi;

import java.util.regex.Pattern;

/** Rules for {@link InkboardModule#id()}. */
public final class ModuleIds {

    /** Lower-case ASCII letter first, then letters, digits or underscores; at most 32 characters. */
    private static final Pattern VALID = Pattern.compile("[a-z][a-z0-9_]{0,31}");

    private ModuleIds() {
    }

    public static boolean isValid(String id) {
        return id != null && VALID.matcher(id).matches();
    }

    /**
     * @return {@code id}
     * @throws IllegalArgumentException if the id is not valid
     */
    public static String requireValid(String id) {
        if (!isValid(id)) {
            throw new IllegalArgumentException(
                    "Invalid module id '" + id + "': expected " + VALID.pattern());
        }
        return id;
    }

    /** The conventional Flyway location of a module: {@code db/migration/<id>}. */
    public static String defaultMigrationLocation(String id) {
        return "db/migration/" + requireValid(id);
    }
}
