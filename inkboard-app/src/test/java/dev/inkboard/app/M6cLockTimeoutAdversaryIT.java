package dev.inkboard.app;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * A writer blocked longer than the session {@code lock_timeout} (5 s) gets
 * 500 {@code internal_error} (logged at ERROR with a stack trace), not 409, everywhere except in the TODO module.
 *
 * <p>{@code DataSourceProperties.SESSION_OPTIONS} says "a writer that waits longer for a row lock fails with SQL
 * state 55P03 (409 for the client)", and the design says 55P03 is "mapped to 409 like
 * 40P01/40001/57014 via SqlStates.CONCURRENCY_FAILURES". Only {@code JpaTodoRepository.translate} maps it; the
 * core's {@code ApiExceptionMapper} and the meal plan's mappers have no such mapping (the same holds for
 * deadlocks, 40P01). Live repro against {@code run-local.sh}: psql holds {@code core_lock 'persons'} FOR UPDATE
 * for 12 s, {@code POST /api/admin/persons} answers after exactly 5.0 s with {@code 500 internal_error}; the log
 * shows "canceling statement due to lock timeout ... state=55P03".
 *
 * <p>Expected: 409 {@code conflict} ("busy, please retry"), as in the TODO module.
 */
class M6cLockTimeoutAdversaryIT {

    private static EmbeddedInkboard server;
    private static ApiClient admin;

    @BeforeAll
    static void start() throws Exception {
        server = EmbeddedInkboard.start();
        admin = PersonsIT.loggedIn(server);
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.close();
        }
    }

    private static Connection blocker() throws Exception {
        Connection connection = DriverManager.getConnection(server.database().jdbcUrl(), server.database().user(),
                server.database().password());
        connection.setAutoCommit(false);
        return connection;
    }

    @Test
    void aPersonWriteBlockedByALockAnswers409NotA500() throws Exception {
        try (Connection lock = blocker(); Statement statement = lock.createStatement()) {
            statement.execute("SELECT lock_name FROM core_lock WHERE lock_name = 'persons' FOR UPDATE");
            HttpResponse<String> response = admin.post("/api/admin/persons",
                    Json.createObjectBuilder().add("name", "Blockiert").build());
            lock.rollback();
            assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
        }
    }

    @Test
    void aMealEntryWriteBlockedByALockAnswers409NotA500() throws Exception {
        String path = "/api/admin/mealplan/entries/2026-12-08/lunch";
        assertThat(admin.put(path, Json.createObjectBuilder().add("text", "Suppe").build()).statusCode())
                .isEqualTo(200);
        try (Connection lock = blocker(); Statement statement = lock.createStatement()) {
            statement.execute("SELECT * FROM mealplan_entry WHERE entry_date = DATE '2026-12-08' AND slot_id = 'lunch'"
                    + " FOR UPDATE");
            HttpResponse<String> response = admin.put(path, Json.createObjectBuilder().add("text", "Eintopf").build());
            lock.rollback();
            assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
        }
    }
}
