package dev.inkboard.core.db;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/**
 * Upgrade of an installation with pages to Flyway core V5: the migration applies to existing data and leaves the new
 * {@code layout_grid} of those pages NULL (unknown); the startup backfill stamps them
 * ({@code LayoutGridBackfillComponentTest}).
 */
class LayoutGridMigrationTest {

    private static Flyway flyway(TestDatabase db, String target) {
        return Flyway.configure(LayoutGridMigrationTest.class.getClassLoader())
                .dataSource(db.jdbcUrl(), db.user(), db.password())
                .locations("classpath:db/migration/core")
                .table("flyway_core_history")
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .target(target)
                .load();
    }

    @Test
    void v5AppliesToPagesSavedUnderV4AndLeavesTheirGridUnknown() throws Exception {
        TestDatabase db = TestPostgres.database(getClass());
        flyway(db, "4").migrate();
        try (Connection connection = DriverManager.getConnection(db.jdbcUrl(), db.user(), db.password())) {
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO core_target (id, name, width,"
                    + " height, rotation, gray_levels, locale, timezone, refresh_seconds, access_token_enc, created_ms,"
                    + " updated_ms) VALUES ('00000000-0000-4000-8000-000000000001', 'Küche', 1072, 1448, 0, 16,"
                    + " 'de-DE', 'Europe/Berlin', 300, 'x', 0, 0)")) {
                insert.executeUpdate();
            }
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO core_page (id, target_id, name,"
                    + " position, layout_version, created_ms, updated_ms) VALUES ('00000000-0000-4000-8000-000000000002',"
                    + " '00000000-0000-4000-8000-000000000001', 'Alt', 0, 3, 0, 0)")) {
                insert.executeUpdate();
            }

            flyway(db, "latest").migrate();

            try (PreparedStatement query = connection.prepareStatement(
                    "SELECT layout_version, layout_grid FROM core_page WHERE id = '00000000-0000-4000-8000-000000000002'");
                    ResultSet row = query.executeQuery()) {
                assertThat(row.next()).isTrue();
                assertThat(row.getInt(1)).as("the page keeps its version").isEqualTo(3);
                assertThat(row.getString(2)).as("grid unknown until the startup backfill").isNull();
            }
        }
    }
}
