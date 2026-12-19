package dev.inkboard.core.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.TestClock;
import dev.inkboard.spi.db.SqlStates;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.Map;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The Kindle fetch takes the target row lock first. A fetch that cannot get it (another writer holds the row past
 * the lock timeout) must reach the global mapper with its SQL state (409 {@code conflict}, retry), never as a
 * 500; a fetch for a target deleted meanwhile is the unknown-target answer (empty, i.e. 401).
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class KindleFetchContentionComponentTest extends ComponentTestBase {

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private SecretCipher cipher;

    @Test
    void aFetchThatCannotLockItsTargetIsATransientConflictNotAServerError() throws Exception {
        TestClock.reset();
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(token)).getId();
        targets.createPage(targetId, "A", null);

        Throwable thrown;
        try (Connection holder = database().dataSource().getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement("SELECT id FROM core_target WHERE id = ? FOR UPDATE")) {
                lock.setString(1, targetId);
                lock.executeQuery().close();
            }
            // lock_timeout 5 s (same as production)
            thrown = catchThrowable(() -> kindle.fetch(targetId, token, Telemetry.from(Map.of("battery", "50")), null));
            holder.rollback();
        }

        assertThat(thrown).as("the fetch waits for the row lock and gives up").isNotNull();
        // what ApiExceptionMapper.classify looks for (409 conflict, Retry-After 1): the SQL state survives every wrapper
        assertThat(SqlStates.find(thrown, SqlStates.CONCURRENCY_FAILURES))
                .as("SQL state in the cause chain of %s", thrown)
                .hasValueSatisfying(e -> assertThat(e.getSQLState()).isEqualTo(SqlStates.LOCK_NOT_AVAILABLE));
        // nothing of the failed fetch was stored, and the next fetch works
        assertThat(targets.batteryHistory(targetId)).isEmpty();
        assertThat(kindle.fetch(targetId, token, Telemetry.from(Map.of("battery", "51")), null)).isPresent();
        assertThat(targets.batteryHistory(targetId)).hasSize(1);
    }

    @Test
    void aFetchForADeletedTargetIsTheUnknownTargetAnswer() {
        TestClock.reset();
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Weg"), cipher.encrypt(token)).getId();
        targets.deleteTarget(targetId);

        assertThat(kindle.fetch(targetId, token, Telemetry.from(Map.of("battery", "50")), null)).isEmpty();
    }
}
