package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.TestClock;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.inject.Inject;
import jakarta.json.Json;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Adversary, M7 round 3.
 *
 * <p>Round 3 makes {@code deleteTarget} take the target row lock first ({@code lockPlaylist}) and then delete the
 * battery samples, widgets and pages. The Kindle fetch ({@code recordVisit}) writes the target row (telemetry,
 * cursor) and inserts a battery sample only when its transaction commits. A device that fetches while its target is
 * being deleted must get the "unknown target" answer (empty, i.e. 401) or its image, never an exception (500), and
 * the delete must not fail either (no deadlock, no lock timeout).
 *
 * <p>Deterministic repro: a third session holds a row lock on a widget of the target's page, so {@code deleteTarget}
 * stops after its target lock; the Kindle fetch with {@code battery=50} then runs and blocks on the target row;
 * releasing the widget lock lets the delete finish.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class KindleFetchDuringTargetDeleteAdversaryComponentTest extends ComponentTestBase {

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private SecretCipher cipher;

    @Override
    public java.util.Properties configuration() {
        System.setProperty(dev.inkboard.core.config.DataDir.PROPERTY, DATA_DIR.toString());
        System.setProperty(dev.inkboard.core.auth.AdminBootstrap.PROPERTY, BOOTSTRAP_PASSWORD);
        return super.configuration();
    }

    @Test
    void aKindleFetchWhileItsTargetIsDeletedIsUnknownTargetNotAnError() throws Exception {
        TestClock.reset();
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(token)).getId();
        String pageId = targets.createPage(targetId, "A", List.of(new WidgetData(null, "core.text", 0, 0, 12, 4,
                Json.createObjectBuilder().add("text", "Hallo").build().toString()))).getId();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection holder = database().dataSource().getConnection();
                Connection probe = database().dataSource().getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement(
                    "SELECT id FROM core_widget WHERE page_id = ? FOR UPDATE")) {
                lock.setString(1, pageId);
                lock.executeQuery().close();
            }
            int baseline = waiting(probe);

            // the admin deletes the target: target row locked, then stuck on the widget DELETE
            Future<?> delete = pool.submit(() -> targets.deleteTarget(targetId));
            awaitWaiting(probe, baseline + 1);

            // meanwhile the Kindle fetches its image and reports its battery
            Future<Optional<KindleService.Image>> fetch = pool.submit(() -> kindle.fetch(targetId, token,
                    Telemetry.from(Map.of("battery", "50")), null));
            awaitWaiting(probe, baseline + 2);

            holder.rollback();

            List<Throwable> failures = new ArrayList<>();
            for (Future<?> call : List.of(delete, fetch)) {
                try {
                    call.get(30, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }
            assertThat(failures).as("a Kindle fetch racing a target delete").isEmpty();
        } finally {
            pool.shutdownNow();
        }
    }

    private static int waiting(Connection probe) throws SQLException {
        try (PreparedStatement query = probe.prepareStatement("SELECT count(*) FROM pg_stat_activity"
                + " WHERE datname = current_database() AND wait_event_type = 'Lock'");
                ResultSet rows = query.executeQuery()) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private static void awaitWaiting(Connection probe, int count) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (waiting(probe) < count) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("expected " + count + " sessions waiting for a lock");
            }
            Thread.sleep(20);
        }
    }
}
