package dev.inkboard.spi.db;

import dev.inkboard.spi.util.Causes;
import java.sql.SQLException;
import java.util.Optional;
import java.util.Set;

/**
 * The PostgreSQL SQL states Inkboard reacts to, and a lookup through exception chains (JPA and JTA wrap
 * the {@link SQLException} several levels deep).
 *
 * <p>Note for callers: in PostgreSQL a failed statement aborts the whole transaction ("current transaction
 * is aborted"), so after catching one of these the transaction can only be rolled back; map the error and
 * leave, never run further SQL in it.
 */
public final class SqlStates {

    /** {@code foreign_key_violation}: the referenced parent row does not exist (any more), or a parent with children is deleted. */
    public static final String FOREIGN_KEY_VIOLATION = "23503";
    /**
     * {@code restrict_violation}: a parent row is deleted (or its key changed) while a foreign key declared
     * {@code ON DELETE RESTRICT} still references it. With the default {@code NO ACTION} the same case is
     * {@link #FOREIGN_KEY_VIOLATION}; see {@link #PARENT_IN_USE}.
     */
    public static final String RESTRICT_VIOLATION = "23001";
    /** A parent row cannot be deleted because children reference it: 23503 ({@code NO ACTION}) or 23001 ({@code RESTRICT}). */
    public static final Set<String> PARENT_IN_USE = Set.of(FOREIGN_KEY_VIOLATION, RESTRICT_VIOLATION);
    /** {@code unique_violation}. */
    public static final String UNIQUE_VIOLATION = "23505";
    /** {@code check_violation}. */
    public static final String CHECK_VIOLATION = "23514";
    /** {@code lock_not_available}: the session's {@code lock_timeout} expired. */
    public static final String LOCK_NOT_AVAILABLE = "55P03";
    /** {@code deadlock_detected}. */
    public static final String DEADLOCK_DETECTED = "40P01";
    /** {@code serialization_failure}. */
    public static final String SERIALIZATION_FAILURE = "40001";
    /** {@code query_canceled}, also raised when the session's {@code statement_timeout} expired. */
    public static final String QUERY_CANCELED = "57014";

    /** Class 08 ({@code connection_exception}): the connection failed or broke (also pgJDBC's socket timeout). */
    public static final String CONNECTION_EXCEPTION_CLASS = "08";
    /** {@code admin_shutdown}: the server is being stopped or restarted ("terminating connection due to administrator command"). */
    public static final String ADMIN_SHUTDOWN = "57P01";
    /** {@code crash_shutdown}: another server process crashed, all sessions are ended while the server recovers. */
    public static final String CRASH_SHUTDOWN = "57P02";
    /** {@code cannot_connect_now}: "the database system is starting up" (startup, crash recovery). */
    public static final String CANNOT_CONNECT_NOW = "57P03";

    /** Operator-intervention states that mean "the server is restarting": transient like class 08. */
    public static final Set<String> SERVER_RESTARTING = Set.of(ADMIN_SHUTDOWN, CRASH_SHUTDOWN, CANNOT_CONNECT_NOW);

    /**
     * A lock wait that gave up, a deadlock or a serialization failure: "busy, retry". Answered with 409
     * {@code conflict} by every REST resource (core {@code ApiExceptionMapper}). Not included: 57014
     * ({@link #QUERY_CANCELED}, a statement that ran too long), answered with 503 {@code database_timeout}.
     */
    public static final Set<String> CONCURRENCY_FAILURES =
            Set.of(LOCK_NOT_AVAILABLE, DEADLOCK_DETECTED, SERIALIZATION_FAILURE);

    private SqlStates() {
    }

    /** The first {@link SQLException} in the cause chain of {@code e} (incl. {@code e}) with one of {@code states}. */
    public static Optional<SQLException> find(Throwable e, Set<String> states) {
        for (Throwable cause : Causes.chain(e)) {
            if (cause instanceof SQLException sql) {
                for (SQLException next = sql; next != null; next = next.getNextException()) {
                    if (next.getSQLState() != null && states.contains(next.getSQLState())) {
                        return Optional.of(next);
                    }
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Whether the cause chain of {@code e} says the database could not be reached or stopped answering: an SQL
     * state of class 08, or a pool that could not hand out a connection in time (no SQL state; recognized by
     * the pool's exception class name, so this class needs no dependency on the pool).
     */
    public static boolean isConnectionFailure(Throwable e) {
        for (Throwable cause : Causes.chain(e)) {
            if (cause instanceof SQLException sql) {
                for (SQLException next = sql; next != null; next = next.getNextException()) {
                    String state = next.getSQLState();
                    if (state != null && state.startsWith(CONNECTION_EXCEPTION_CLASS)) {
                        return true;
                    }
                    if (next.getClass().getSimpleName().equals("PoolExhaustedException")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Whether the database is <b>not available right now</b> but may well be in a moment: a connection failure
     * ({@link #isConnectionFailure}: class 08, socket timeout, exhausted pool) or a server that is stopping,
     * restarting or still starting up / recovering (57P01, 57P02, 57P03). The startup retries on these, and every
     * REST resource answers them with 503 {@code database_unavailable} and {@code Retry-After}.
     */
    public static boolean isTransientUnavailable(Throwable e) {
        return isConnectionFailure(e) || find(e, SERVER_RESTARTING).isPresent();
    }

    /** Whether the cause chain of {@code e} contains an SQL error with {@code state}. */
    public static boolean is(Throwable e, String state) {
        return find(e, Set.of(state)).isPresent();
    }
}
