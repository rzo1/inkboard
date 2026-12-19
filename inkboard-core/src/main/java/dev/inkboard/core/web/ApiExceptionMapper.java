package dev.inkboard.core.web;

import dev.inkboard.spi.db.SqlStates;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.ApiResponses;
import jakarta.transaction.TransactionalException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Turns every exception of the REST API into a JSON error. Unexpected exceptions are logged with
 * their stack trace and answered with a plain 500 that reveals nothing about the cause.
 */
@Provider
public class ApiExceptionMapper implements ExceptionMapper<Throwable> {

    private static final Logger LOG = LogManager.getLogger(ApiExceptionMapper.class);

    @Override
    public Response toResponse(Throwable exception) {
        Throwable cause = exception;
        // the transaction interceptor wraps what fails while it commits or rolls back
        while (cause instanceof TransactionalException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof ApiError api) {
            // the core's and the modules' errors (ApiException is an ApiError)
            return ApiResponses.error(api);
        }
        if (cause instanceof dev.inkboard.spi.security.SecretCipher.SecretException) {
            // a stored secret encrypted with another key (database restored without its secret.key): not a bug,
            // the admin has to enter the secret again (or regenerate a device token)
            LOG.warn("REST request: a stored secret cannot be decrypted with the key of this installation");
            return Responses.error(409, "secret_unreadable",
                    "A stored secret cannot be decrypted with the key of this installation; enter it again",
                    java.util.List.of()).build();
        }
        Response database = database(cause);
        if (database != null) {
            return database;
        }
        if (cause instanceof WebApplicationException web && web.getResponse().hasEntity()
                && web.getResponse().getMediaType() != null
                && web.getResponse().getMediaType().isCompatible(jakarta.ws.rs.core.MediaType.APPLICATION_JSON_TYPE)
                && web.getResponse().getStatus() < 500) {
            // a module's own JSON error ({code, message}) thrown as a WebApplicationException carrying the
            // finished response (the weather module)
            return web.getResponse();
        }
        if (cause instanceof WebApplicationException web) {
            int status = web.getResponse().getStatus();
            // routing errors of the container (404, 405, 415, ...): same JSON shape, no details
            String code = switch (status) {
                case 404 -> "not_found";
                case 405 -> "method_not_allowed";
                case 406 -> "not_acceptable";
                case 415 -> "unsupported_media_type";
                default -> status >= 500 ? "internal_error" : "bad_request";
            };
            if (status >= 500) {
                LOG.error("REST request failed", cause);
            }
            Response.ResponseBuilder response = Responses.error(status, code, "HTTP " + status, java.util.List.of());
            Object allow = web.getResponse().getHeaders().getFirst("Allow");
            if (allow != null) {
                response.header("Allow", allow);
            }
            return response.build();
        }
        LOG.error("REST request failed", cause);
        return Responses.error(500, "internal_error", "Internal server error");
    }

    /**
     * Database states every resource answers the same way, whichever module it belongs to (M6c):
     * <ul>
     *   <li>55P03 (lock timeout), 40P01 (deadlock), 40001 (serialization failure): 409 {@code conflict}, a
     *       concurrent writer held the data; retrying is safe ({@code Retry-After: 1});</li>
     *   <li>57014 (statement timeout): 503 {@code database_timeout} ({@code Retry-After: 10});</li>
     *   <li>connection failures (class 08, pool exhausted, socket timeout) and a restarting server (57P01,
     *       57P02, 57P03): 503 {@code database_unavailable}
     *       ({@code Retry-After: 10}).</li>
     * </ul>
     * Logged at WARN without stack trace (the state and its message only: no SQL parameters).
     */
    static Response database(Throwable cause) {
        DatabaseAnswer answer = classify(cause);
        if (answer == null) {
            return null;
        }
        LOG.warn("REST request: {}: answered {}", answer.reason(), answer.status());
        return Responses.error(answer.status(), answer.code(), answer.message(), java.util.List.of())
                .header("Retry-After", answer.retryAfterSeconds()).build();
    }

    /**
     * The device endpoint's answer for a transient database state, or {@code null} if {@code e} is
     * none: always 503 with {@code Retry-After}. The Kindle fetch script retries 5xx and gives up on
     * every 4xx except 408/429 ("refused"), so a lock or deadlock contention must not be the admin
     * API's 409 there. The admin API keeps 409 ({@link #database}).
     */
    public static Response deviceDatabase(Throwable e) {
        DatabaseAnswer answer = deviceClassify(e);
        if (answer == null) {
            return null;
        }
        LOG.warn("Kindle request: {}: answered {}", answer.reason(), answer.status());
        return Responses.error(answer.status(), answer.code(), answer.message(), java.util.List.of())
                .header("Retry-After", answer.retryAfterSeconds()).build();
    }

    /** {@link #classify} for the device endpoint: contention becomes 503 {@code database_busy} (pure logic). */
    static DatabaseAnswer deviceClassify(Throwable e) {
        DatabaseAnswer answer = classify(e);
        if (answer == null || answer.status() == 503) {
            return answer;
        }
        return new DatabaseAnswer(503, "database_busy", "The server is busy, please retry",
                answer.retryAfterSeconds(), answer.reason());
    }

    /** What {@link #database} answers; {@code reason} is for the log only (SQL state, never a driver message). */
    record DatabaseAnswer(int status, String code, String message, int retryAfterSeconds, String reason) {
    }

    /** The database condition of {@code cause}, or {@code null} if it is none of them (pure logic, unit-tested). */
    static DatabaseAnswer classify(Throwable cause) {
        java.util.Optional<java.sql.SQLException> busy = SqlStates.find(cause, SqlStates.CONCURRENCY_FAILURES);
        if (busy.isPresent()) {
            return new DatabaseAnswer(409, "conflict", "The data is being changed elsewhere, please retry", 1,
                    "a concurrent writer held the data (SQL state " + busy.get().getSQLState() + ")");
        }
        if (SqlStates.is(cause, SqlStates.QUERY_CANCELED)) {
            return new DatabaseAnswer(503, "database_timeout", "The database took too long, please retry", 10,
                    "a statement ran into the statement timeout");
        }
        if (SqlStates.isTransientUnavailable(cause)) {
            return new DatabaseAnswer(503, "database_unavailable", "The database is not reachable right now", 10,
                    "the database is not reachable");
        }
        return null;
    }
}
