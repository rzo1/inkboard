package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.db.SqlStates;
import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M1 round 2: BLOCKER (root cause of the round-1 "Check constraint invalid" anomaly), kept as
 * a regression test after the switch to PostgreSQL (M6c).
 *
 * <p>The defect was in H2 2.4.240, which kept every CHECK constraint bound to the session that created it:
 * once Flyway's connection (non-JTA pool, {@code MinIdle = 0}) was closed, every write that evaluated a
 * constraint failed until the next restart. The scenario is database independent and cheap, so it stays:
 * migrate on a connection of its own, close it, then write through another connection.
 *
 * <p>Expected: writes keep working after the connection that ran the migrations is closed, and the CHECK
 * constraints are still enforced.
 */
class CheckConstraintAfterMigrationAdversaryTest {

    @Test
    void targetsCanBeWrittenAfterTheMigratingConnectionIsClosed() throws Exception {
        TestDatabase db = TestPostgres.database(getClass());
        try (Connection application = DriverManager.getConnection(db.jdbcUrl(), db.user(), db.password())) {
            // like ModuleMigrator at startup: Flyway on its own connection, which is closed afterwards
            Flyway.configure(getClass().getClassLoader())
                    .dataSource(db.jdbcUrl(), db.user(), db.password())
                    .locations("classpath:db/migration/core")
                    .table("flyway_core_history")
                    .baselineOnMigrate(true)
                    .baselineVersion("0")
                    .load()
                    .migrate();

            assertThatCode(() -> {
                try (PreparedStatement insert = application.prepareStatement("INSERT INTO core_target (id, name,"
                        + " width, height, rotation, gray_levels, locale, timezone, refresh_seconds, access_token_enc,"
                        + " created_ms, updated_ms) VALUES ('00000000-0000-4000-8000-000000000001', 'Küche', 1072,"
                        + " 1448, 0, 16, 'de-DE', 'Europe/Berlin', 300, 'x', 0, 0)")) {
                    insert.executeUpdate();
                }
            }).as("INSERT into core_target after the migrating connection was closed").doesNotThrowAnyException();

            assertThatThrownBy(() -> {
                try (PreparedStatement insert = application.prepareStatement("INSERT INTO core_target (id, name,"
                        + " width, height, rotation, gray_levels, locale, timezone, refresh_seconds, access_token_enc,"
                        + " created_ms, updated_ms) VALUES ('00000000-0000-4000-8000-000000000002', 'Flur', 1072,"
                        + " 1448, 45, 16, 'de-DE', 'Europe/Berlin', 300, 'x', 0, 0)")) {
                    insert.executeUpdate();
                }
            }).as("rotation 45 violates ck_core_target_rotation")
                    .satisfies(e -> assertThat(SqlStates.is(e, SqlStates.CHECK_VIOLATION)).isTrue());
        }
    }
}
