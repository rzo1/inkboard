package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.testsupport.TestDatabase;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * E2E: stop the server, check the database directly, start again on the same data directory and database
 * (the persistent-volume case of the compose stack).
 *
 * <p>The server must close its connections when the application is undeployed: TomEE closes the pools of
 * {@code jdbc/inkboard} and {@code jdbc/inkboardNonJta}. The check looks at PostgreSQL's
 * {@code pg_stat_activity} from the test's own connection: after the stop no other session may be left on
 * the server's database. The second start in the same JVM is the redeploy case.
 *
 * <p>Limitation of tomee-embedded: only the first container of a JVM gets REST endpoints, so
 * {@code /health} can be called on the first start only. The second start is verified through
 * the application log and the database content.
 */
class RestartIT {

    @Test
    void dataAndMigrationHistorySurviveARestartAndTheConnectionsAreClosedOnStop() throws Exception {
        Path dataDir;
        TestDatabase database;
        try (EmbeddedInkboard first = EmbeddedInkboard.start()) {
            dataDir = first.dataDir();
            database = first.database();
            assertThat(first.get("/health/ready").body()).contains("\"status\":\"UP\"");
            assertThat(first.output()).contains("Module 'core': 7 migration(s) applied")
                    .contains("Database: PostgreSQL");
        }

        assertThat(otherSessions(database)).as("server sessions left after the stop").isZero();
        assertThat(strings(database, "SELECT table_name FROM information_schema.tables"
                + " WHERE table_schema = current_schema()"))
                .contains("core_setting", "core_target", "core_admin", "core_person", "flyway_schema_history_core",
                        "calendar_subscription", "calendar_event", "flyway_schema_history_calendar",
                        "mealplan_entry", "flyway_schema_history_mealplan", "messages_message",
                        "flyway_schema_history_messages", "flyway_schema_history_weather", "todo_item",
                        "flyway_schema_history_todo", "waste_subscription", "waste_pickup",
                        "flyway_schema_history_waste");
        // every registered module has migrations now; a module without any (no history table) is covered by
        // the core's CoreComponentTest (NoMigrationsModule)
        database.execute("INSERT INTO core_setting (setting_key, setting_value, updated_ms)"
                + " VALUES ('restart.it', 'kept', 0)");

        String secondOutput;
        try (EmbeddedInkboard second = EmbeddedInkboard.start(dataDir, database)) {
            secondOutput = second.output();
        }
        assertThat(secondOutput)
                .contains("Module 'core': 0 migration(s) applied")
                .doesNotContain("Module 'core': 7 migration(s) applied")
                .doesNotContain("Generated bootstrap admin password")
                .contains("Inkboard started");

        // closed again after the second stop (redeploy case), the data is still there
        assertThat(otherSessions(database)).as("server sessions left after the second stop").isZero();
        assertThat(strings(database, "SELECT setting_value FROM core_setting WHERE setting_key = 'restart.it'"))
                .containsExactly("kept");
    }

    /** Sessions on the database other than the one asking (the pools close asynchronously: short wait). */
    private static int otherSessions(TestDatabase database) throws Exception {
        long deadline = System.nanoTime() + 10_000_000_000L;
        int count;
        do {
            count = Integer.parseInt(strings(database, "SELECT count(*) FROM pg_stat_activity"
                    + " WHERE datname = current_database() AND pid <> pg_backend_pid()").getFirst());
            if (count == 0) {
                return 0;
            }
            Thread.sleep(200);
        } while (System.nanoTime() < deadline);
        return count;
    }

    private static List<String> strings(TestDatabase database, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Connection connection = database.dataSource().getConnection();
                Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                values.add(rows.getString(1));
            }
        }
        return values;
    }
}
