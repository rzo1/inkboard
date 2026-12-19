package dev.inkboard.weather.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;

/**
 * Weather migration V2 against PostgreSQL: orphaned overrides of the V1 scheme are removed, then the override
 * references {@code core_target} with {@code ON DELETE CASCADE}.
 */
class StationOverrideForeignKeyTest {

    private static final String INSERT = "INSERT INTO weather_station_override (target_id, station_id, station_name,"
            + " latitude, longitude, elevation_m, updated_ms) VALUES ('%s', 'K2689', 'Lauffen', 49.07, 9.15, 172, 0)";

    @Test
    void orphansAreRemovedAndDeletingATargetDeletesItsOverride() throws Exception {
        TestDatabase db = TestPostgres.freshDatabase("weather-fk");
        try (Connection c = DriverManager.getConnection(db.jdbcUrl(), db.user(), db.password());
                Statement s = c.createStatement()) {
            s.execute("CREATE TABLE core_target (id VARCHAR(36) PRIMARY KEY)");
            s.execute("INSERT INTO core_target (id) VALUES ('kept')");
            flyway(db).target(MigrationVersion.fromVersion("1")).load().migrate();
            s.execute(INSERT.formatted("kept"));
            s.execute(INSERT.formatted("deleted-before-v2"));

            flyway(db).load().migrate();
            assertThat(targets(s)).containsExactly("kept");

            assertThatThrownBy(() -> s.execute(INSERT.formatted("no-such-target")))
                    .isInstanceOfSatisfying(SQLException.class,
                            e -> assertThat(e.getSQLState()).isEqualTo("23503"));
            s.execute("DELETE FROM core_target WHERE id = 'kept'");
            assertThat(targets(s)).isEmpty();
        }
    }

    private static org.flywaydb.core.api.configuration.FluentConfiguration flyway(TestDatabase db) {
        return Flyway.configure().dataSource(db.jdbcUrl(), db.user(), db.password())
                .locations("classpath:db/migration/weather").table("flyway_history_weather")
                .baselineOnMigrate(true).baselineVersion("0");
    }

    private static List<String> targets(Statement s) throws SQLException {
        List<String> ids = new ArrayList<>();
        try (ResultSet rs = s.executeQuery("SELECT target_id FROM weather_station_override ORDER BY target_id")) {
            while (rs.next()) {
                ids.add(rs.getString(1));
            }
        }
        return ids;
    }
}
