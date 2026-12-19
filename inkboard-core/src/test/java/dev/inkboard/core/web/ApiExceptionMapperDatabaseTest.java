package dev.inkboard.core.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.PersistenceException;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The database conditions every endpoint answers the same way (M6c adversary round 1, MAJOR 1). The HTTP side
 * (status, body, {@code Retry-After}) is covered end to end by {@code M6cLockTimeoutAdversaryIT}.
 */
class ApiExceptionMapperDatabaseTest {

    @ParameterizedTest
    @CsvSource({
            "55P03, 409, conflict, 1",
            "40P01, 409, conflict, 1",
            "40001, 409, conflict, 1",
            "57014, 503, database_timeout, 10",
            "08001, 503, database_unavailable, 10",
            "08006, 503, database_unavailable, 10"})
    void sqlStatesAnywhereInTheCauseChain(String state, int status, String code, int retryAfter) {
        SQLException sql = new SQLException("driver message with host db.example", state);
        RuntimeException wrapped = new IllegalStateException("service",
                new PersistenceException("jpa", new RuntimeException("openjpa", sql)));

        ApiExceptionMapper.DatabaseAnswer answer = ApiExceptionMapper.classify(wrapped);

        assertThat(answer).isNotNull();
        assertThat(answer.status()).isEqualTo(status);
        assertThat(answer.code()).isEqualTo(code);
        assertThat(answer.retryAfterSeconds()).isEqualTo(retryAfter);
        assertThat(answer.message() + answer.reason()).doesNotContain("driver message");
    }

    @ParameterizedTest
    @CsvSource({"55P03, database_busy, 1", "40P01, database_busy, 1",
            "40001, database_busy, 1", "57014, database_timeout, 10", "57P01, database_unavailable, 10",
            "08006, database_unavailable, 10"})
    void theDeviceEndpointAnswersEveryTransientStateWith503(String state, String code, int retryAfter) {
        RuntimeException wrapped = new IllegalStateException("service",
                new PersistenceException("jpa", new SQLException("driver message", state)));

        ApiExceptionMapper.DatabaseAnswer answer = ApiExceptionMapper.deviceClassify(wrapped);

        // the fetch script retries 5xx and gives up on a 4xx such as the admin API's 409
        assertThat(answer.status()).isEqualTo(503);
        assertThat(answer.code()).isEqualTo(code);
        assertThat(answer.retryAfterSeconds()).isEqualTo(retryAfter);
        assertThat(ApiExceptionMapper.classify(wrapped).status()).as("admin API unchanged")
                .isEqualTo(code.equals("database_busy") ? 409 : 503);
        assertThat(ApiExceptionMapper.deviceClassify(new RuntimeException(new SQLException("fk", "23503")))).isNull();
    }

    @Test
    void aStateInTheNextExceptionOfABatchCounts() {
        SQLException batch = new SQLException("batch", "XX000");
        batch.setNextException(new SQLException("lock", "55P03"));

        assertThat(ApiExceptionMapper.classify(new RuntimeException(batch)).status()).isEqualTo(409);
    }

    @Test
    void aTransientConnectionExceptionIsUnavailable() {
        assertThat(ApiExceptionMapper.classify(
                new RuntimeException(new SQLTransientConnectionException("no connection", "08001"))).code())
                .isEqualTo("database_unavailable");
    }

    @Test
    void otherDatabaseErrorsAreLeftToTheRestOfTheMapper() {
        assertThat(ApiExceptionMapper.classify(new RuntimeException(new SQLException("syntax", "42601")))).isNull();
        assertThat(ApiExceptionMapper.classify(new RuntimeException(new SQLException("fk", "23503")))).isNull();
        assertThat(ApiExceptionMapper.classify(new IllegalArgumentException("no SQL at all"))).isNull();
    }
}
