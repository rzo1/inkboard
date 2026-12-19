package dev.inkboard.core.backup;

import dev.inkboard.core.config.DataDirectory;
import dev.inkboard.core.web.ApiException;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.Semaphore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * {@code GET /api/admin/backup}: downloads a logical backup of the database ({@link BackupService}) as
 * {@code inkboard-backup-<UTC time>.sql.gz}. Admin session required (like everything under
 * {@code /api/admin}); a GET, so the PWA can offer it as a plain download link.
 *
 * <p>The backup is written to a temporary file in the data directory first and sent with its length only
 * when it is complete, so a failure is an error answer, never a truncated file that looks fine. One backup
 * at a time (409 {@code conflict} for a second one meanwhile).
 */
@Path("/admin/backup")
public class BackupResource {

    private static final Logger LOG = LogManager.getLogger(BackupResource.class);

    private static final Semaphore RUNNING = new Semaphore(1);

    private static final String PART_PREFIX = ".backup-";

    private static final String PART_SUFFIX = ".sql.gz.part";

    private static final DateTimeFormatter FILE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss'Z'").withZone(ZoneOffset.UTC);

    @Inject
    private BackupService backups;

    @Inject
    private DataDirectory dataDirectory;

    @Inject
    private Clock clock;

    @GET
    public Response download() {
        if (!RUNNING.tryAcquire()) {
            throw new ApiException(409, "conflict", "A backup is being created right now, try again in a moment");
        }
        java.nio.file.Path file = null;
        try {
            Instant now = clock.instant();
            removeStaleParts(now);
            file = Files.createTempFile(dataDirectory.path(), PART_PREFIX, PART_SUFFIX);
            try (OutputStream out = Files.newOutputStream(file)) {
                backups.writeGzip(out, now);
            }
            long size = Files.size(file);
            java.nio.file.Path complete = file;
            file = null; // the stream below deletes it
            StreamingOutput body = output -> {
                try {
                    Files.copy(complete, output);
                } finally {
                    Files.deleteIfExists(complete);
                }
            };
            LOG.info("Backup created ({} bytes)", size);
            return Response.ok(body, "application/gzip")
                    .header("Content-Disposition",
                            "attachment; filename=\"inkboard-backup-" + FILE_TIME.format(now) + ".sql.gz\"")
                    .header("Content-Length", size)
                    .header("Cache-Control", "no-store")
                    .build();
        } catch (IOException e) {
            LOG.warn("Backup failed: {}", e.getMessage());
            throw new ApiException(500, "backup_failed", "The backup could not be created (see the server log)");
        } finally {
            RUNNING.release();
            if (file != null) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }

    /** Temp files a crash or an aborted download left behind (older than an hour: no running download's). */
    private void removeStaleParts(Instant now) {
        try (DirectoryStream<java.nio.file.Path> parts =
                Files.newDirectoryStream(dataDirectory.path(), PART_PREFIX + "*" + PART_SUFFIX)) {
            for (java.nio.file.Path part : parts) {
                if (Files.getLastModifiedTime(part).toInstant().isBefore(now.minus(Duration.ofHours(1)))) {
                    Files.deleteIfExists(part);
                }
            }
        } catch (IOException e) {
            LOG.warn("Could not remove old backup temp files: {}", e.getMessage());
        }
    }
}
