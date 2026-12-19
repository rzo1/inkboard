package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.TestClock;
import dev.inkboard.spi.util.Causes;
import dev.inkboard.spi.web.ApiError;
import jakarta.inject.Inject;
import jakarta.json.Json;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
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
 * Adversary, M7 round 4.
 *
 * <p>Found by the round-4 load test against {@code run-local.sh} (two clients deleting pages): {@code DELETE
 * /api/admin/targets/{id}/pages/{pageId}} answered 500 {@code internal_error} with an OpenJPA
 * {@code OptimisticLockException} at commit. {@code deletePage} reads the page before it takes the target row lock
 * ({@code touchPlaylist}); a second delete of the same page waits for that lock, then removes an entity whose row is
 * already gone: the DELETE matches 0 rows and the commit fails. The same holds for {@code deleteTarget} (target read
 * before {@code lockPlaylist}, then {@code em.remove} of a deleted row).
 *
 * <p>Expected: the second delete is the "not found" answer (404) or a no-op, never a server error. Deterministic
 * repro: a third session holds the target row, both deletes read and then wait for it; releasing it lets them run
 * one after the other.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class ConcurrentDeleteAdversaryComponentTest extends ComponentTestBase {

    @Inject
    private TargetService targets;

    @Override
    public java.util.Properties configuration() {
        System.setProperty(dev.inkboard.core.config.DataDir.PROPERTY, DATA_DIR.toString());
        System.setProperty(dev.inkboard.core.auth.AdminBootstrap.PROPERTY, BOOTSTRAP_PASSWORD);
        return super.configuration();
    }

    @Test
    void twoDeletesOfTheSamePageAreNotAServerError() throws Exception {
        TestClock.reset();
        String targetId = targets.createTarget(TargetData.defaults("Flur"), "x").getId();
        targets.createPage(targetId, "Keep", null);
        String pageId = targets.createPage(targetId, "Gone", List.of(new WidgetData(null, "core.text", 0, 0, 12, 4,
                Json.createObjectBuilder().add("text", "Hallo").build().toString()))).getId();

        List<Throwable> failures = race(targetId, () -> targets.deletePage(targetId, pageId),
                () -> targets.deletePage(targetId, pageId));

        assertThat(failures).as("the second of two concurrent deletes of one page: 404 or nothing, never a 500")
                .allSatisfy(ConcurrentDeleteAdversaryComponentTest::isNotFound);
    }

    @Test
    void twoDeletesOfTheSameTargetAreNotAServerError() throws Exception {
        TestClock.reset();
        String targetId = targets.createTarget(TargetData.defaults("Bad"), "x").getId();
        targets.createPage(targetId, "A", null);

        List<Throwable> failures = race(targetId, () -> targets.deleteTarget(targetId),
                () -> targets.deleteTarget(targetId));

        assertThat(failures).as("the second of two concurrent deletes of one target: 404 or nothing, never a 500")
                .allSatisfy(ConcurrentDeleteAdversaryComponentTest::isNotFound);
    }

    private static void isNotFound(Throwable failure) {
        assertThat(Causes.find(failure, ApiError.class).map(ApiError::status))
                .as("cause chain of %s", failure).contains(404);
    }

    private List<Throwable> race(String targetId, Runnable first, Runnable second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Throwable> failures = new ArrayList<>();
        try (Connection holder = database().dataSource().getConnection();
                Connection probe = database().dataSource().getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement(
                    "SELECT id FROM core_target WHERE id = ? FOR UPDATE")) {
                lock.setString(1, targetId);
                lock.executeQuery().close();
            }
            int baseline = waiting(probe);
            Future<?> a = pool.submit(first);
            awaitWaiting(probe, baseline + 1);
            Future<?> b = pool.submit(second);
            awaitWaiting(probe, baseline + 2);
            holder.rollback();
            for (Future<?> call : List.of(a, b)) {
                try {
                    call.get(30, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return failures;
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
