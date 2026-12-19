package dev.inkboard.photo.store;

import dev.inkboard.photo.widget.RotationMemory;
import dev.inkboard.spi.db.Jdbc;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * The photo rotations' rounds in the database ({@code photo_rotation}), so a round survives restarts and updates of
 * the container and is part of the backup. Each call is a transaction of its own ({@code REQUIRES_NEW}): a failure
 * never marks a transaction of the render path rollback-only; the widget then falls back to memory. Only the local
 * database, never the network.
 */
@ApplicationScoped
@Transactional(Transactional.TxType.REQUIRES_NEW)
public class PhotoRotationStore implements RotationMemory {

    /** Rotations not used for this long are deleted (old layouts, deleted targets). */
    static final Duration RETENTION = Duration.ofDays(90);
    private static final long PRUNE_INTERVAL_MS = Duration.ofDays(1).toMillis();

    @Inject
    private Jdbc jdbc;

    @Inject
    private Clock clock;

    private volatile long lastPrune;

    @Override
    public Optional<State> load(String key) {
        return jdbc.queryOne("SELECT step, current_id, round, shown FROM photo_rotation WHERE rotation_key = ?",
                rs -> new State(rs.getLong(1), rs.getString(2), rs.getLong(3), split(rs.getString(4))), hash(key));
    }

    @Override
    public void store(String key, State state) {
        long now = clock.millis();
        jdbc.update("INSERT INTO photo_rotation (rotation_key, step, current_id, round, shown, updated_ms) "
                + "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (rotation_key) DO UPDATE SET step = EXCLUDED.step, "
                + "current_id = EXCLUDED.current_id, round = EXCLUDED.round, shown = EXCLUDED.shown, "
                + "updated_ms = EXCLUDED.updated_ms", hash(key), state.step(), state.current(), state.round(),
                String.join(",", state.shown()), now);
        if (now - lastPrune > PRUNE_INTERVAL_MS) {
            lastPrune = now;
            jdbc.update("DELETE FROM photo_rotation WHERE updated_ms < ?", now - RETENTION.toMillis());
        }
    }

    private static List<String> split(String shown) {
        return shown == null || shown.isEmpty() ? List.of() : Arrays.asList(shown.split(","));
    }

    static String hash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 missing", e);
        }
    }
}
