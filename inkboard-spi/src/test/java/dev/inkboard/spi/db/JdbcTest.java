package dev.inkboard.spi.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.testsupport.TestPostgres;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The JDBC helper against PostgreSQL (one database for this class, see {@link TestPostgres}). */
class JdbcTest {

    private Jdbc jdbc;

    @BeforeEach
    void setUp() {
        jdbc = new Jdbc(TestPostgres.database(JdbcTest.class).dataSource());
        jdbc.execute("DROP TABLE IF EXISTS item");
        jdbc.execute("CREATE TABLE item (id INT PRIMARY KEY, name VARCHAR(50), note VARCHAR(50), "
                + "at TIMESTAMP WITH TIME ZONE, kind VARCHAR(10))");
    }

    @Test
    void updateQueryAndQueryOneWithParameters() {
        assertThat(jdbc.update("INSERT INTO item (id, name, note) VALUES (?, ?, ?)", 1, "Küche", null)).isEqualTo(1);
        jdbc.update("INSERT INTO item (id, name, note) VALUES (?, ?, ?)", 2, "Bad", "x");

        assertThat(jdbc.query("SELECT name FROM item ORDER BY id", row -> row.getString(1)))
                .containsExactly("Küche", "Bad");
        assertThat(jdbc.queryOne("SELECT note FROM item WHERE id = ?", row -> row.getString(1), 1)).isEmpty();
        assertThat(jdbc.queryOne("SELECT name FROM item WHERE id = ?", row -> row.getString(1), 2)).contains("Bad");
        assertThat(jdbc.queryOne("SELECT name FROM item WHERE id = ?", row -> row.getString(1), 3)).isEmpty();
        assertThatThrownBy(() -> jdbc.queryOne("SELECT name FROM item", row -> row.getString(1)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void instantsAndEnumsAreBound() {
        Instant at = Instant.parse("2026-12-06T13:52:00.123Z");
        jdbc.update("INSERT INTO item (id, at, kind) VALUES (?, ?, ?)", 1, at, Thread.State.NEW);

        assertThat(jdbc.queryOne("SELECT at, kind FROM item WHERE id = 1",
                row -> row.getObject(1, java.time.OffsetDateTime.class).toInstant() + " " + row.getString(2)))
                .contains(at + " NEW");
    }

    @Test
    void sqlErrorsBecomeJdbcExceptionsWithTheCause() {
        assertThatThrownBy(() -> jdbc.update("INSERT INTO nope VALUES (1)"))
                .isInstanceOf(JdbcException.class)
                .satisfies(e -> assertThat((Object) ((JdbcException) e).sqlException()).isNotNull());
        jdbc.update("INSERT INTO item (id) VALUES (1)");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO item (id) VALUES (1)"))
                .satisfies(e -> assertThat(SqlStates.is(e, SqlStates.UNIQUE_VIOLATION)).isTrue());
    }

    @Test
    void withConnectionGivesTheConnectionAndClosesIt() {
        String product = jdbc.withConnection(connection -> connection.getMetaData().getDatabaseProductName());

        assertThat(product).isEqualTo("PostgreSQL");
    }

    @Test
    void connectionsHaveTheBoundedLockAndStatementTimeouts() {
        assertThat(jdbc.queryOne("SHOW lock_timeout", row -> row.getString(1))).contains("5s");
        assertThat(jdbc.queryOne("SHOW statement_timeout", row -> row.getString(1))).contains("8s");
    }
}
