package dev.inkboard.core.security;

import dev.inkboard.core.config.FileAccess;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The key file of the installation: {@value #KEY_BYTES} random bytes in the data directory,
 * created on first start, readable and writable by the owner only.
 *
 * <p>An existing file is never replaced: secrets encrypted with it would be lost. A file with an
 * unexpected size makes the start fail instead.
 */
public final class SecretKeyFile {

    public static final String FILE_NAME = "secret.key";
    public static final int KEY_BYTES = 32;

    private static final Logger LOG = LogManager.getLogger(SecretKeyFile.class);
    private static final Set<PosixFilePermission> OWNER_ONLY = PosixFilePermissions.fromString("rw-------");

    private SecretKeyFile() {
    }

    /**
     * @return the key
     * @throws IllegalStateException if the file cannot be created or read, or is not a key file
     */
    public static byte[] loadOrCreate(Path file) {
        boolean posix = Files.getFileAttributeView(file.getParent(), java.nio.file.attribute.PosixFileAttributeView.class)
                != null;
        try {
            if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    create(file, posix);
                    LOG.info("Created the secret key file {} (keep it together with the database: without it,"
                            + " stored secrets cannot be decrypted)", file);
                } catch (FileAlreadyExistsException e) {
                    // created by a concurrent start; read it below
                }
            }
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalStateException("Secret key file " + file + " is not a regular file");
            }
            if (posix) {
                Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(file, LinkOption.NOFOLLOW_LINKS);
                if (!OWNER_ONLY.containsAll(permissions)) {
                    LOG.warn("Secret key file {} was accessible for others ({}); restricting it to the owner",
                            file, PosixFilePermissions.toString(permissions));
                    Files.setPosixFilePermissions(file, OWNER_ONLY);
                }
            }
            byte[] key = Files.readAllBytes(file);
            if (key.length != KEY_BYTES) {
                throw new IllegalStateException("Secret key file " + file + " has " + key.length
                        + " bytes, expected " + KEY_BYTES + ". Restore the original file; it is never"
                        + " regenerated automatically because stored secrets depend on it");
            }
            return key;
        } catch (IOException e) {
            String hint = e instanceof java.nio.file.AccessDeniedException
                    ? " (permission denied). The file must belong to the user Inkboard runs as, e.g. on the host:"
                            + " chown 568:568 <data dir>/" + FILE_NAME + " && chmod 600 <data dir>/" + FILE_NAME
                            + " (see guide/operations.md, \"Backup and restore\")"
                    : "";
            throw new IllegalStateException("Secret key file " + file + " cannot be used: "
                    + e.getClass().getSimpleName() + hint + "; " + FileAccess.describe(file, "file")
                    + (Files.exists(file, LinkOption.NOFOLLOW_LINKS) ? ""
                            : "; data " + FileAccess.describe(file.getParent(), "directory")
                                    .replaceFirst("^process [^;]*; ", "")), e);
        }
    }

    private static void create(Path file, boolean posix) throws IOException {
        byte[] key = new byte[KEY_BYTES];
        new SecureRandom().nextBytes(key);
        // written to a temporary file first, so a crash never leaves a short key file behind
        Path temp = file.resolveSibling(FILE_NAME + ".tmp-" + Long.toHexString(new SecureRandom().nextLong()));
        try {
            if (posix) {
                Files.createFile(temp, PosixFilePermissions.asFileAttribute(OWNER_ONLY));
            } else {
                Files.createFile(temp);
                temp.toFile().setReadable(false, false);
                temp.toFile().setWritable(false, false);
                temp.toFile().setReadable(true, true);
                temp.toFile().setWritable(true, true);
            }
            // the bytes reach the disk before the name does: after a power loss the key file is either missing (and
            // created again, nothing was encrypted with it yet) or complete, never empty or short
            try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(key);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            // fails with FileAlreadyExistsException if another process was faster: never overwrite
            Files.createLink(file, temp);
        } catch (UnsupportedOperationException e) {
            // no hard links on this file system
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new FileAlreadyExistsException(file.toString());
            }
            Files.move(temp, file);
        } finally {
            Files.deleteIfExists(temp);
        }
        syncDirectory(file.getParent());
    }

    /**
     * Makes the new directory entry durable (fsync of the directory). Best effort: not every platform can open a
     * directory as a channel (Windows); the file content itself was forced already.
     */
    static void syncDirectory(Path directory) {
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (IOException | UnsupportedOperationException e) {
            LOG.debug("Could not fsync the directory {} ({})", directory, e.toString());
        }
    }
}
