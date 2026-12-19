package dev.inkboard.core.net;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.db.DatabaseConfig;
import org.junit.jupiter.api.Test;

/** The database host names that are exempt from the connect-time outbound policy. */
class OutboundGuardInfrastructureHostsTest {

    @Test
    void theHostsOfAJdbcUrlAreFound() {
        assertThat(OutboundGuard.jdbcHosts("jdbc:postgresql://db:5432/inkboard")).containsExactly("db");
        assertThat(OutboundGuard.jdbcHosts("jdbc:postgresql://db/inkboard?ssl=false")).containsExactly("db");
        assertThat(OutboundGuard.jdbcHosts("jdbc:postgresql://pg1:5432,pg2:5433/inkboard"))
                .containsExactly("pg1", "pg2");
        assertThat(OutboundGuard.jdbcHosts("jdbc:postgresql://[fd00::5]:5432/inkboard")).containsExactly("fd00::5");
        assertThat(OutboundGuard.jdbcHosts("jdbc:postgresql://user@db:5432/inkboard")).containsExactly("db");
        assertThat(OutboundGuard.jdbcHosts("jdbc:postgresql:inkboard")).isEmpty();
    }

    /** The exemption reads the database setting the server really uses ({@code inkboard.db.url} / {@code INKBOARD_DB_URL}). */
    @Test
    void theConfiguredDatabaseHostIsExempt() {
        assertThat(OutboundGuard.DB_URL).isEqualTo(DatabaseConfig.URL).isEqualTo("inkboard.db.url");
        String before = System.getProperty(OutboundGuard.DB_URL);
        System.setProperty(OutboundGuard.DB_URL, "jdbc:postgresql://pg-of-the-compose-stack:5432/inkboard");
        try {
            assertThat(OutboundGuard.infrastructureHosts()).contains("pg-of-the-compose-stack");
        } finally {
            if (before == null) {
                System.clearProperty(OutboundGuard.DB_URL);
            } else {
                System.setProperty(OutboundGuard.DB_URL, before);
            }
        }
    }

    /** Without a setting the server connects to the default URL's host, which is exempt as well. */
    @Test
    void withoutASettingTheDefaultDatabaseHostIsExempt() {
        String before = System.getProperty(OutboundGuard.DB_URL);
        System.clearProperty(OutboundGuard.DB_URL);
        try {
            if (System.getenv("INKBOARD_DB_URL") == null) {
                assertThat(OutboundGuard.infrastructureHosts()).contains("localhost");
            }
        } finally {
            if (before != null) {
                System.setProperty(OutboundGuard.DB_URL, before);
            }
        }
    }
}
