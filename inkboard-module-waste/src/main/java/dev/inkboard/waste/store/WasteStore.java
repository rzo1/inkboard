package dev.inkboard.waste.store;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.waste.ical.ParsedFeed;
import dev.inkboard.waste.ical.Pickup;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import jakarta.transaction.Transactional;
import java.io.StringReader;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The pickup cache in the database (plain JDBC through the core's {@link Jdbc} helper on the JTA DataSource: bulk
 * rows and set-based updates): fetch state, the document of the last successful fetch and the expanded pickups.
 *
 * <p>Writes run in a container transaction, so pickups, document and state of a subscription change together, and
 * only if the subscription still has the fetch revision the refresh started with (its URL or credentials did not
 * change meanwhile). Reads never wait for a fetch: the network work and the expansion happen before the short write
 * transaction; readers see the last committed state.
 */
@ApplicationScoped
public class WasteStore {

    /** Feed problems kept per subscription for the UI. */
    public static final int MAX_STORED_PROBLEMS = 5;
    /** Most pickups returned by one read (a widget shows a handful). */
    public static final int MAX_PICKUPS_PER_READ = 5_000;

    private static final int BATCH = 500;

    @Inject
    private Jdbc jdbc;

    /** For tests without CDI. */
    public static WasteStore of(Jdbc jdbc) {
        WasteStore store = new WasteStore();
        store.jdbc = jdbc;
        return store;
    }

    // ---- reads ----------------------------------------------------------------------------

    public List<SubscriptionView> subscriptions() {
        return jdbc.query("SELECT s.id, s.name, s.enabled, s.refresh_hours, s.fetch_revision, " + STATE_COLUMNS
                + " FROM waste_subscription s LEFT JOIN waste_fetch_state f ON f.subscription_id = s.id "
                + "ORDER BY s.name, s.id", rows -> new SubscriptionView(rows.getLong("id"), rows.getString("name"),
                        rows.getBoolean("enabled"), rows.getInt("refresh_hours"), rows.getInt("fetch_revision"),
                        state(rows)));
    }

    public FetchState state(long subscriptionId) {
        return jdbc.queryOne("SELECT " + STATE_COLUMNS + " FROM waste_fetch_state f WHERE f.subscription_id = ?",
                WasteStore::state, subscriptionId).orElse(FetchState.NONE);
    }

    /** The document of the last successful fetch. */
    public Optional<String> document(long subscriptionId) {
        return jdbc.queryOne("SELECT document FROM waste_fetch_state WHERE subscription_id = ?",
                rows -> rows.getString(1), subscriptionId);
    }

    /** Cached pickups of the enabled subscriptions in {@code [from, to]}, by day. */
    public List<StoredPickup> pickups(LocalDate from, LocalDate to) {
        return jdbc.query("SELECT p.subscription_id, p.pickup_date, p.summary FROM waste_pickup p "
                + "JOIN waste_subscription s ON s.id = p.subscription_id "
                + "WHERE s.enabled = TRUE AND p.pickup_date >= ? AND p.pickup_date <= ? "
                + "ORDER BY p.pickup_date, p.subscription_id, p.seq FETCH FIRST " + MAX_PICKUPS_PER_READ + " ROWS ONLY",
                rows -> new StoredPickup(rows.getLong(1), rows.getObject(2, LocalDate.class), rows.getString(3)),
                from, to);
    }

    // ---- writes ---------------------------------------------------------------------------

    /**
     * Stores a successful fetch with a new document: document, pickups and state, all or nothing.
     *
     * @return {@code false} if nothing was stored (subscription deleted or its source changed meanwhile)
     */
    @Transactional
    public boolean storeFetched(long subscriptionId, int fetchRevision, String document, ParsedFeed feed, ZoneId zone,
            String etag, String lastModified, Instant now) {
        if (!lockRevision(subscriptionId, fetchRevision)) {
            return false;
        }
        replacePickups(subscriptionId, feed.pickups());
        upsertState(subscriptionId);
        jdbc.update("UPDATE waste_fetch_state SET etag = ?, last_modified = ?, last_attempt_ms = ?, last_success_ms = ?, "
                + "consecutive_failures = 0, data_fetched_ms = ?, document = ? WHERE subscription_id = ?",
                cut(etag, 512), cut(lastModified, 100), now.toEpochMilli(), now.toEpochMilli(), now.toEpochMilli(),
                storable(document), subscriptionId);
        storeExpansion(subscriptionId, feed, zone);
        return true;
    }

    /**
     * The source confirmed the stored document (304). {@code feed} is the stored document expanded again for the
     * current window, or {@code null} if there was nothing to expand.
     *
     * @return {@code false} if nothing was recorded
     */
    @Transactional
    public boolean storeUnchanged(long subscriptionId, int fetchRevision, ParsedFeed feed, ZoneId zone, String etag,
            String lastModified, Instant now) {
        if (!lockRevision(subscriptionId, fetchRevision)) {
            return false;
        }
        upsertState(subscriptionId);
        if (feed != null) {
            replacePickups(subscriptionId, feed.pickups());
            storeExpansion(subscriptionId, feed, zone);
        }
        jdbc.update("UPDATE waste_fetch_state SET etag = ?, last_modified = ?, last_attempt_ms = ?, last_success_ms = ?, "
                + "consecutive_failures = 0 WHERE subscription_id = ?", cut(etag, 512), cut(lastModified, 100),
                now.toEpochMilli(), now.toEpochMilli(), subscriptionId);
        return true;
    }

    /**
     * The stored document expanded again for a new window or zone (no fetch; fetch times unchanged).
     *
     * @return {@code false} if nothing was stored
     */
    @Transactional
    public boolean storeExpanded(long subscriptionId, int fetchRevision, ParsedFeed feed, ZoneId zone) {
        if (!lockRevision(subscriptionId, fetchRevision)) {
            return false;
        }
        upsertState(subscriptionId);
        replacePickups(subscriptionId, feed.pickups());
        storeExpansion(subscriptionId, feed, zone);
        return true;
    }

    /**
     * A failed attempt; the stored pickups stay. Only if the source is still the one that was fetched.
     *
     * @return {@code false} if nothing was recorded
     */
    @Transactional
    public boolean recordFailure(long subscriptionId, int fetchRevision, String code, String message, Instant now) {
        if (!lockRevision(subscriptionId, fetchRevision)) {
            return false;
        }
        upsertState(subscriptionId);
        jdbc.update("UPDATE waste_fetch_state SET last_attempt_ms = ?, last_failure_ms = ?, last_error = ?, "
                + "last_error_code = ?, consecutive_failures = consecutive_failures + 1 WHERE subscription_id = ?",
                now.toEpochMilli(), now.toEpochMilli(), cut(message, 400), cut(code, 32), subscriptionId);
        return true;
    }

    /** Forgets the cached data of a subscription whose source changed: the old pickups are not the new source's. */
    @Transactional
    public void clearData(long subscriptionId) {
        jdbc.update("DELETE FROM waste_pickup WHERE subscription_id = ?", subscriptionId);
        jdbc.update("DELETE FROM waste_fetch_state WHERE subscription_id = ?", subscriptionId);
    }

    private void storeExpansion(long subscriptionId, ParsedFeed feed, ZoneId zone) {
        JsonArrayBuilder problems = Json.createArrayBuilder();
        feed.problems().stream().limit(MAX_STORED_PROBLEMS).map(problem -> cut(problem, 300)).forEach(problems::add);
        jdbc.update("UPDATE waste_fetch_state SET window_from = ?, window_to = ?, window_zone = ?, event_count = ?, "
                + "pickup_count = ?, problem_count = ?, problems = ? WHERE subscription_id = ?", feed.from(), feed.to(),
                zone.getId(), feed.eventCount(), feed.pickups().size(), feed.problems().size(),
                problems.build().toString(), subscriptionId);
    }

    private void replacePickups(long subscriptionId, List<Pickup> pickups) {
        jdbc.update("DELETE FROM waste_pickup WHERE subscription_id = ?", subscriptionId);
        jdbc.withConnection(connection -> {
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO waste_pickup "
                    + "(subscription_id, seq, pickup_date, summary) VALUES (?, ?, ?, ?)")) {
                int seq = 0;
                int pending = 0;
                for (Pickup pickup : pickups) {
                    insert.setLong(1, subscriptionId);
                    insert.setInt(2, seq++);
                    insert.setObject(3, pickup.date());
                    insert.setString(4, cut(pickup.summary(), 300));
                    insert.addBatch();
                    if (++pending == BATCH) {
                        insert.executeBatch();
                        pending = 0;
                    }
                }
                if (pending > 0) {
                    insert.executeBatch();
                }
            }
            return null;
        });
    }

    /** Locks the subscription row and checks its revision; false if it is gone or changed. */
    private boolean lockRevision(long subscriptionId, int fetchRevision) {
        Optional<Integer> revision = jdbc.queryOne(
                "SELECT fetch_revision FROM waste_subscription WHERE id = ? FOR UPDATE", rows -> rows.getInt(1),
                subscriptionId);
        return revision.isPresent() && revision.get() == fetchRevision;
    }

    private void upsertState(long subscriptionId) {
        jdbc.update("INSERT INTO waste_fetch_state (subscription_id) VALUES (?) ON CONFLICT (subscription_id) DO NOTHING",
                subscriptionId);
    }

    // ---- mapping --------------------------------------------------------------------------

    private static final String STATE_COLUMNS = "f.subscription_id AS state_id, f.etag, f.last_modified, "
            + "f.last_attempt_ms, f.last_success_ms, f.last_failure_ms, f.last_error, f.last_error_code, "
            + "f.consecutive_failures, f.data_fetched_ms, f.window_from, f.window_to, f.window_zone, f.event_count, "
            + "f.pickup_count, f.problem_count, f.problems";

    private static FetchState state(ResultSet rows) throws SQLException {
        rows.getLong("state_id");
        if (rows.wasNull()) {
            return FetchState.NONE;
        }
        return new FetchState(rows.getString("etag"), rows.getString("last_modified"), instant(rows, "last_attempt_ms"),
                instant(rows, "last_success_ms"), instant(rows, "last_failure_ms"), rows.getString("last_error"),
                rows.getString("last_error_code"), rows.getInt("consecutive_failures"),
                instant(rows, "data_fetched_ms"), rows.getObject("window_from", LocalDate.class),
                rows.getObject("window_to", LocalDate.class), rows.getString("window_zone"), rows.getInt("event_count"),
                rows.getInt("pickup_count"),
                rows.getInt("problem_count"), problems(rows.getString("problems")));
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        long value = rows.getLong(column);
        return rows.wasNull() ? null : Instant.ofEpochMilli(value);
    }

    private static List<String> problems(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try (JsonReader reader = Json.createReader(new StringReader(json))) {
            JsonArray array = reader.readArray();
            List<String> list = new ArrayList<>();
            for (JsonValue value : array) {
                if (value instanceof JsonString text) {
                    list.add(text.getString());
                }
            }
            return list;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** Text as PostgreSQL can store it: without U+0000, which {@code text} columns refuse. */
    static String storable(String value) {
        return value == null || value.indexOf(0) < 0 ? value : value.replace("\0", "");
    }

    static String cut(String raw, int max) {
        String value = storable(raw);
        if (value == null || value.length() <= max) {
            return value;
        }
        int end = max;
        if (Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(0, end);
    }
}
