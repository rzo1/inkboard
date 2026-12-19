package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.kindle.PageWindow;
import dev.inkboard.core.kindle.Playlist;
import dev.inkboard.core.target.PageEntity;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.TestClock;
import dev.inkboard.spi.db.SqlStates;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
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
 * Adversary, M7 round 2 (MINOR).
 *
 * <p>The round-1 fix makes {@code TargetService.updatePage} take the target row lock ({@code lockPlaylist}) when
 * {@code enabled} is given, so it is ordered with {@code savePlaylist}. But {@code lockPlaylist} starts with
 * {@code em.flush()}: when the same PATCH also renames the page ({@code {name, enabled}}, accepted by
 * {@code PATCH /api/admin/targets/{id}/pages/{pageId}}), the page row is written, and locked, <em>before</em> the
 * target row. {@code savePlaylist} locks the target row first and the page rows last. Opposite lock order:
 * PostgreSQL detects a deadlock (40P01) and aborts one of them.
 *
 * <p>Deterministic repro: a third session holds a row lock on a window of page A, so {@code savePlaylist} stops
 * between its target lock and its page writes (DELETE of the windows); the PATCH then locks page A (name) and waits
 * for the target; releasing the window lock lets {@code savePlaylist} reach page A: deadlock.
 *
 * <p>Expected: one lock order (target row, then page rows) everywhere, so both calls succeed one after the other.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class PlaylistLockOrderAdversaryComponentTest extends ComponentTestBase {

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
    void renamingAndDisablingAPageDuringAPlaylistSaveDoesNotDeadlock() throws Exception {
        TestClock.reset();
        String targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(kindle.newToken()))
                .getId();
        PageEntity a = targets.createPage(targetId, "A", null);
        PageEntity b = targets.createPage(targetId, "B", null);
        PageWindow morning = new PageWindow(6 * 60, 9 * 60, EnumSet.of(DayOfWeek.MONDAY));
        targets.replaceWindows(targetId, a.getId(), List.of(morning));
        int version = targets.playlist(targetId).version();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection holder = database().dataSource().getConnection();
                Connection probe = database().dataSource().getConnection()) {
            holder.setAutoCommit(false);
            try (PreparedStatement lock = holder.prepareStatement(
                    "SELECT id FROM core_page_window WHERE page_id = ? FOR UPDATE")) {
                lock.setString(1, a.getId());
                lock.executeQuery().close();
            }
            int baseline = waiting(probe);

            // the editor saves the playlist (A disabled): target row locked, then stuck on the window DELETE
            Future<?> save = pool.submit(() -> targets.savePlaylist(targetId, version, List.of(
                    new Playlist.Entry(a.getId(), false, List.of(morning)),
                    new Playlist.Entry(b.getId(), true, List.of()))));
            awaitWaiting(probe, baseline + 1);

            // meanwhile the API renames A and enables it in one PATCH: page row first, then the target row
            Future<?> patch = pool.submit(() -> targets.updatePage(targetId, a.getId(), "A renamed", true, null));
            awaitWaiting(probe, baseline + 2);

            holder.rollback();

            List<Throwable> failures = new ArrayList<>();
            for (Future<?> call : List.of(save, patch)) {
                try {
                    call.get(30, TimeUnit.SECONDS);
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                }
            }
            assertThat(failures)
                    .as("deadlock (40P01) between savePlaylist and updatePage{name, enabled}")
                    .noneMatch(e -> SqlStates.find(e, Set.of(SqlStates.DEADLOCK_DETECTED)).isPresent())
                    .isEmpty();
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
