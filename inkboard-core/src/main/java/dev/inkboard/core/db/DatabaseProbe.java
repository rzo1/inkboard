package dev.inkboard.core.db;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import dev.inkboard.spi.db.Jdbc;

/**
 * Answers "can the application use its database right now?" for the readiness check.
 *
 * <p>Besides {@code SELECT 1} the probe really writes: it inserts and deletes a row of the always
 * empty table {@code core_probe} (evaluating its CHECK constraint) in a local transaction that is
 * rolled back, so a database that can still be read but not written is reported as not ready, and
 * nothing is ever left behind. Cheap: one connection, two statements on an empty table.
 *
 * <p>The probe is called on every {@code /health/ready} request, so it logs only when the state
 * changes: one WARN line (exception type and message, no stack trace) when the database stops
 * answering, one INFO line when it is back.
 */
@ApplicationScoped
public class DatabaseProbe {

    /**
     * @param reachable a query against the database succeeded
     * @param migrated  all module migrations were applied at startup
     * @param error     short reason when not reachable (exception type only, no message: JDBC
     *                  messages can contain URLs or user names), otherwise {@code null}
     */
    public record Result(boolean reachable, boolean migrated, String error) {

        public boolean ok() {
            return reachable && migrated;
        }
    }

    private static final Logger LOG = LogManager.getLogger(DatabaseProbe.class);

    private final Jdbc jdbc;
    private final ModuleMigrator migrator;
    private final AtomicBoolean failing = new AtomicBoolean();

    /** For the CDI client proxy only. */
    protected DatabaseProbe() {
        this(null, null);
    }

    @Inject
    public DatabaseProbe(Jdbc jdbc, ModuleMigrator migrator) {
        this.jdbc = jdbc;
        this.migrator = migrator;
    }

    /** Readiness answers within this time whatever the database does (healthcheck budget: 10 s). */
    static final long DEADLINE_MILLIS = 3_000;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "inkboard-db-probe");
        thread.setDaemon(true);
        return thread;
    });

    /** The probe currently running (or the last one) and when it was started (nanoTime). */
    private Future<Result> running;
    private long runningSince;

    /**
     * The probe with a deadline: a database that stops answering (frozen, paused, partitioned) is reported as
     * not reachable after {@link #DEADLINE_MILLIS} instead of holding the request. Single-flight: a caller that
     * overlaps a running probe joins it and waits for its result within that probe's deadline (two readiness
     * requests of a healthy database both get "reachable"); only once the running probe has missed its deadline
     * (stuck until the driver's socket timeout ends it) do further calls answer "not reachable" at once instead
     * of piling up threads.
     */
    public Result check() {
        boolean migrated = migrator.isMigrated();
        Future<Result> probe;
        long waitNanos;
        synchronized (this) {
            long now = System.nanoTime();
            long deadline = TimeUnit.MILLISECONDS.toNanos(DEADLINE_MILLIS);
            if (running != null && !running.isDone()) {
                long left = deadline - (now - runningSince);
                if (left <= 0) {
                    return new Result(false, migrated, "timeout");
                }
                probe = running;
                waitNanos = left;
            } else {
                probe = worker.submit(this::checkNow);
                running = probe;
                runningSince = now;
                waitNanos = deadline;
            }
        }
        try {
            return probe.get(waitNanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            if (failing.compareAndSet(false, true)) {
                LOG.warn("Database readiness probe failed: no answer within {} ms (logged once until the database "
                        + "is back)", DEADLINE_MILLIS);
            }
            return new Result(false, migrated, "timeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, migrated, "interrupted");
        } catch (ExecutionException e) {
            return new Result(false, migrated, e.getCause().getClass().getSimpleName());
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    private Result checkNow() {
        boolean migrated = migrator.isMigrated();
        try {
            Integer one = jdbc.queryOne("SELECT 1", row -> row.getInt(1)).orElse(null);
            if (one == null || one != 1) {
                if (failing.compareAndSet(false, true)) {
                    LOG.warn("Database readiness probe failed: SELECT 1 returned {}", one);
                }
                return new Result(false, migrated, "unexpected result");
            }
            if (migrated) {
                writeProbe();
            }
            if (failing.compareAndSet(true, false)) {
                LOG.info("Database readiness probe succeeds again");
            }
            return new Result(true, migrated, null);
        } catch (RuntimeException e) {
            if (failing.compareAndSet(false, true)) {
                LOG.warn("Database readiness probe failed: {}; cause: {} (logged once until the database is back)",
                        e.toString(), rootCause(e).toString());
            }
            return new Result(false, migrated, e.getClass().getSimpleName());
        }
    }

    /** INSERT and DELETE in one local transaction on one connection, always rolled back. */
    private void writeProbe() {
        jdbc.withConnection(connection -> {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                try (java.sql.PreparedStatement insert =
                        connection.prepareStatement("INSERT INTO core_probe (id, probe_value) VALUES (1, 42)")) {
                    insert.executeUpdate();
                }
                try (java.sql.PreparedStatement delete =
                        connection.prepareStatement("DELETE FROM core_probe WHERE id = 1")) {
                    if (delete.executeUpdate() != 1) {
                        throw new java.sql.SQLException("probe row not found");
                    }
                }
                return null;
            } finally {
                connection.rollback();
                connection.setAutoCommit(autoCommit);
            }
        });
    }

    private static Throwable rootCause(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        return cause;
    }
}
