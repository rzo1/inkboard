package dev.inkboard.spi.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SqlStatesTest {

    @ParameterizedTest
    @ValueSource(strings = {"08001", "08006", "08004", "57P01", "57P02", "57P03"})
    void transientlyUnavailableStatesAnywhereInTheChain(String state) {
        RuntimeException wrapped = new RuntimeException("jpa", new RuntimeException(new SQLException("x", state)));

        assertThat(SqlStates.isTransientUnavailable(wrapped)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"57014", "55P03", "40P01", "23503", "42P01", "28P01", "3D000"})
    void otherStatesAreNot(String state) {
        // 28P01 (wrong password) and 3D000 (no such database) are configuration errors, not "wait a moment"
        assertThat(SqlStates.isTransientUnavailable(new RuntimeException(new SQLException("x", state)))).isFalse();
    }

    @Test
    void aStateInTheNextExceptionCounts() {
        SQLException batch = new SQLException("batch", "XX000");
        batch.setNextException(new SQLException("shutdown", "57P01"));

        assertThat(SqlStates.isTransientUnavailable(batch)).isTrue();
    }

    @Test
    void anExhaustedPoolWithoutStateIsUnavailable() {
        assertThat(SqlStates.isTransientUnavailable(new RuntimeException(new PoolExhaustedException()))).isTrue();
        assertThat(SqlStates.isTransientUnavailable(new IllegalStateException("no SQL"))).isFalse();
    }

    /** Named like the pool's exception: recognized by its simple name. */
    private static final class PoolExhaustedException extends SQLException {
        PoolExhaustedException() {
            super("Timeout: Pool empty");
        }
    }
}
