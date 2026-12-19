package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.InkboardStartup;
import dev.inkboard.core.web.ApiExceptionMapper;
import jakarta.persistence.PersistenceException;
import java.lang.reflect.Method;
import java.sql.SQLException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Adversary M6c round 2 (MAJOR, same root cause as {@code DatabaseInRecoveryAtStartupAdversaryIT}): PostgreSQL's
 * "operator intervention" states of class 57P (not class 08) are neither "not reachable yet" for the startup retry
 * nor "unavailable" for the REST mapper.
 *
 * <p>Seen live against {@code run-local.sh} with {@code docker restart} of the database: one Kindle request got
 * {@code 500 internal_error} (ERROR log with stack trace) from
 * {@code ReportingSQLException: FATAL: the database system is starting up} (57P03) in
 * {@code TargetService.findTarget}. A stop/restart of PostgreSQL also ends running sessions with 57P01
 * ({@code terminating connection due to administrator command}); 57P02 is a crash shutdown. All three mean "the
 * database is not available right now": expected 503 {@code database_unavailable} (with {@code Retry-After}), and
 * at startup a retry instead of an aborted deployment (57P03 at deployment: 404 forever) or {@code System.exit(1)}
 * (57P03 in the background retry).
 *
 * <p>The checks call the two package-private classifiers by reflection ({@code ApiExceptionMapper.classify},
 * {@code InkboardStartup.unreachable}): the unit test classpath has no JAX-RS runtime to build a Response.
 */
class PostgresShutdownStatesAdversaryTest {

    @ParameterizedTest
    @CsvSource({
            "57P01, terminating connection due to administrator command",
            "57P02, terminating connection because of crash of another server process",
            "57P03, the database system is starting up"})
    void restartStatesAreAnsweredAsUnavailable(String state, String message) throws Exception {
        Throwable failure = new PersistenceException("openjpa", new RuntimeException(new SQLException(
                "FATAL: " + message, state)));
        Method classify = ApiExceptionMapper.class.getDeclaredMethod("classify", Throwable.class);
        classify.setAccessible(true);
        Object answer = classify.invoke(null, failure);
        assertThat(answer).as("REST answer for SQL state %s (null = 500 internal_error)", state).isNotNull();
        Method status = answer.getClass().getDeclaredMethod("status");
        status.setAccessible(true);
        assertThat(status.invoke(answer)).as("status for %s", state).isEqualTo(503);
    }

    @ParameterizedTest
    @CsvSource({
            "57P01, terminating connection due to administrator command",
            "57P03, the database system is starting up"})
    void restartStatesAreRetriedAtStartup(String state, String message) throws Exception {
        Throwable failure = new RuntimeException("JDBC failure", new SQLException("FATAL: " + message, state));
        Method unreachable = InkboardStartup.class.getDeclaredMethod("unreachable", Throwable.class);
        unreachable.setAccessible(true);
        assertThat(unreachable.invoke(null, failure)).as("startup retries on SQL state %s", state).isEqualTo(true);
    }
}
