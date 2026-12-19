package dev.inkboard.core.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * Who may access a file or directory, for startup error messages: the process's UID/GID and the owner and mode of the
 * path (or, if it does not exist, of its nearest existing parent), as far as the platform tells. Names and modes are
 * not secret; contents are never read.
 */
public final class FileAccess {

    private FileAccess() {
    }

    /**
     * "process uid=568 gid=568; file owner uid=0 gid=0 mode=rw-------", with {@code noun} ("file", "directory") for
     * the path; for a missing path "...; the directory does not exist; nearest existing parent '/mnt' owner ...".
     */
    public static String describe(Path path, String noun) {
        StringBuilder text = new StringBuilder("process ").append(processIds());
        try {
            if (Files.exists(path)) {
                text.append("; ").append(noun).append(' ').append(owner(path));
            } else {
                text.append("; the ").append(noun).append(" does not exist");
                Path parent = path.toAbsolutePath().getParent();
                while (parent != null && !Files.exists(parent)) {
                    parent = parent.getParent();
                }
                if (parent != null && noun.equals("directory")) {
                    text.append("; nearest existing parent '").append(parent).append("' ").append(owner(parent));
                }
            }
        } catch (RuntimeException | IOException e) {
            text.append("; ").append(noun).append(" owner/mode unknown");
        }
        return text.toString();
    }

    private static String owner(Path path) throws IOException {
        return "owner uid=" + Files.getAttribute(path, "unix:uid") + " gid=" + Files.getAttribute(path, "unix:gid")
                + " mode=" + PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
    }

    /** "uid=568 gid=568" of this process, or "user=name" where the platform has no UIDs. */
    public static String processIds() {
        try {
            com.sun.security.auth.module.UnixSystem unix = new com.sun.security.auth.module.UnixSystem();
            return "uid=" + unix.getUid() + " gid=" + unix.getGid();
        } catch (RuntimeException | LinkageError e) {
            return "user=" + System.getProperty("user.name");
        }
    }
}
