package dev.inkboard.wifi.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.testsupport.TestPostgres;
import dev.inkboard.wifi.component.WifiComponentTestBase;
import dev.inkboard.wifi.web.WifiResource;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.transaction.TransactionalException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Adversary: DELETE of a network racing a concurrent writer of the same row. The service flushes the versioned
 * {@code DELETE ... WHERE id = ? AND version = ?} without handling OpenJPA's OptimisticLockException (unlike
 * MessageService.delete), so the admin API answers {@code 500 internal_error} and logs an ERROR stack trace
 * instead of {@code 404}/{@code 409}.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class WifiDeleteRaceAdversaryTest extends WifiComponentTestBase {

    @Inject
    private WifiResource resource;

    @Inject
    private Jdbc jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM wifi_network");
    }

    private String create() {
        String body = "{\"name\":\"Gast\",\"ssid\":\"Gast\",\"security\":\"WPA\",\"password\":\"fake-pass-123\"}";
        String json = (String) resource.create(body.getBytes(StandardCharsets.UTF_8)).getEntity();
        return Json.createReader(new StringReader(json)).readObject().getString("id");
    }

    /** What the core's ApiExceptionMapper would see (it unwraps TransactionalException only). */
    private static Throwable mapped(Throwable e) {
        Throwable cause = e;
        while (cause instanceof TransactionalException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private Throwable deleteWhileAnotherTransactionCommits(String id, String concurrentSql) throws Exception {
        try (Connection other = TestPostgres.database(getClass()).dataSource().getConnection()) {
            other.setAutoCommit(false);
            try (PreparedStatement statement = other.prepareStatement(concurrentSql)) {
                statement.setLong(1, Long.parseLong(id));
                assertThat(statement.executeUpdate()).isEqualTo(1);
            }
            // the DELETE below waits for the row lock of the other transaction, which commits after a second
            CompletableFuture<Void> commit = CompletableFuture.runAsync(() -> {
                try {
                    Thread.sleep(1000);
                    other.commit();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            Throwable failure = null;
            try {
                resource.delete(id);
            } catch (Throwable e) {
                failure = e;
            }
            commit.get(20, TimeUnit.SECONDS);
            return failure;
        }
    }

    @Test
    void aDeleteRacingAnUpdateIsAClientErrorNotA500() throws Exception {
        String id = create();
        Throwable failure = deleteWhileAnotherTransactionCommits(id,
                "UPDATE wifi_network SET name = 'geändert', version = version + 1 WHERE id = ?");
        assertThat(failure).as("the delete raced a committed update").isNotNull();
        assertThat(mapped(failure)).as("mapped to a 500 by ApiExceptionMapper: %s", failure)
                .isInstanceOf(ApiError.class);
        assertThat(((ApiError) mapped(failure)).status()).isIn(404, 409);
    }

    @Test
    void twoConcurrentDeletesAre204And404NotA500() throws Exception {
        String id = create();
        Throwable failure = deleteWhileAnotherTransactionCommits(id, "DELETE FROM wifi_network WHERE id = ?");
        if (failure != null) {
            assertThat(mapped(failure)).as("mapped to a 500 by ApiExceptionMapper: %s", failure)
                    .isInstanceOf(ApiError.class);
            assertThat(((ApiError) mapped(failure)).status()).isEqualTo(404);
        }
    }
}
