package dev.inkboard.calendar.cache;

import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.FeedProblem;
import dev.inkboard.calendar.model.PayloadDocument;
import dev.inkboard.calendar.model.RecurrenceInfo;
import dev.inkboard.calendar.subscription.Subscription;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.PersonRef;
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
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The calendar cache in the database (plain JDBC through the core's {@link Jdbc} helper on the JTA
 * DataSource: bulk rows and set-based updates, where JPA does not fit): fetch state, the raw feed
 * documents of the last successful fetch, and the expanded events of the stored window.
 *
 * <p>Writes run in a container transaction ({@code @Transactional}), so events, documents and state
 * of a subscription always change together. Reads never wait for a fetch: a refresh does its network
 * work and the expansion first and only then stores the result in one short transaction; readers
 * see the last committed state (MVCC).
 */
@ApplicationScoped
public class CalendarStore implements CalendarSource {

    /** Most events returned by one {@link #events} call (a widget shows tens). */
    public static final int MAX_EVENTS_PER_READ = 5000;
    /** Feed problems kept per subscription for the UI. */
    public static final int MAX_STORED_PROBLEMS = 5;

    private static final int BATCH = 500;

    @Inject
    private Jdbc jdbc;

    /** For tests without CDI. */
    public static CalendarStore of(Jdbc jdbc) {
        CalendarStore store = new CalendarStore();
        store.jdbc = jdbc;
        return store;
    }

    // ---- reads ----------------------------------------------------------------------------

    @Override
    public List<SubscriptionView> subscriptions() {
        return jdbc.query("SELECT s.id, s.name, s.owner_person_id, s.color, s.gray_tone, s.enabled, s.refresh_minutes, "
                + "s.fetch_revision, " + STATE_COLUMNS + " FROM calendar_subscription s "
                + "LEFT JOIN calendar_fetch_state f ON f.subscription_id = s.id ORDER BY s.name, s.id", rows -> {
                    long ownerId = rows.getLong("owner_person_id");
                    PersonRef owner = rows.wasNull() ? PersonRef.SHARED : PersonRef.of(ownerId);
                    int tone = rows.getInt("gray_tone");
                    Integer grayTone = rows.wasNull() ? null : tone;
                    return new SubscriptionView(rows.getLong("id"), rows.getString("name"), owner,
                            Subscription.effectiveTone(grayTone, rows.getString("color")), rows.getBoolean("enabled"),
                            rows.getInt("refresh_minutes"), rows.getInt("fetch_revision"), state(rows));
                });
    }

    /** The fetch state of one subscription ({@link FetchState#NONE} if it was never fetched). */
    public FetchState state(long subscriptionId) {
        return jdbc.queryOne("SELECT " + STATE_COLUMNS + " FROM calendar_fetch_state f WHERE f.subscription_id = ?",
                CalendarStore::state, subscriptionId).orElse(FetchState.NONE);
    }

    /** The stored documents of the last successful fetch, in their order. */
    public List<PayloadDocument> documents(long subscriptionId) {
        return jdbc.query("SELECT source, etag, ics FROM calendar_document WHERE subscription_id = ? ORDER BY position",
                rows -> new PayloadDocument(rows.getString("source"), rows.getString("etag"), rows.getString("ics")),
                subscriptionId);
    }

    @Override
    public List<CalendarEvent> events(Collection<Long> subscriptionIds, Instant from, Instant to, ZoneId zone) {
        if (subscriptionIds.isEmpty() || !to.isAfter(from)) {
            return List.of();
        }
        List<Long> ids = subscriptionIds.stream().distinct().limit(200).toList();
        String in = ids.stream().map(id -> "?").collect(Collectors.joining(", "));
        List<Object> params = new ArrayList<>(ids);
        // one day of margin: all-day events are stored with the instants of the expansion zone
        params.add(to.plusSeconds(86_400).toEpochMilli());
        params.add(from.minusSeconds(86_400).toEpochMilli());
        List<CalendarEvent> events = jdbc.query("SELECT subscription_id, uid, recurrence_id, title, location, all_day, "
                + "start_ms, end_ms, start_date, end_date FROM calendar_event WHERE subscription_id IN (" + in + ") "
                + "AND start_ms < ? AND end_ms >= ? ORDER BY start_ms, subscription_id, seq "
                + "FETCH FIRST " + MAX_EVENTS_PER_READ + " ROWS ONLY", rows -> event(rows, zone), params.toArray());
        return events.stream().filter(event -> event != null).toList();
    }

    private static CalendarEvent event(ResultSet rows, ZoneId zone) throws SQLException {
        String calendarId = Long.toString(rows.getLong("subscription_id"));
        String recurrenceId = rows.getString("recurrence_id");
        RecurrenceInfo recurrence = recurrenceId == null || recurrenceId.isEmpty() ? RecurrenceInfo.SINGLE
                : new RecurrenceInfo(RecurrenceInfo.Kind.OCCURRENCE, recurrenceId);
        boolean allDay = rows.getBoolean("all_day");
        ZonedDateTime start;
        ZonedDateTime end;
        try {
            if (allDay) {
                LocalDate startDate = rows.getObject("start_date", LocalDate.class);
                LocalDate endDate = rows.getObject("end_date", LocalDate.class);
                if (startDate == null || endDate == null) {
                    return null;
                }
                start = startDate.atStartOfDay(zone);
                end = (endDate.isAfter(startDate) ? endDate : startDate.plusDays(1)).atStartOfDay(zone);
            } else {
                start = Instant.ofEpochMilli(rows.getLong("start_ms")).atZone(zone);
                end = Instant.ofEpochMilli(rows.getLong("end_ms")).atZone(zone);
                if (end.isBefore(start)) {
                    end = start;
                }
            }
        } catch (DateTimeException e) {
            return null;
        }
        return new CalendarEvent(calendarId, rows.getString("uid"), rows.getString("title"), rows.getString("location"),
                start, end, allDay, recurrence);
    }

    // ---- writes ---------------------------------------------------------------------------

    /**
     * Stores the result of a successful fetch with a new body: documents, events and state, all or
     * nothing, and only if the subscription still exists with {@code fetchRevision} (its source did not
     * change while the fetch ran).
     *
     * @return {@code false} if nothing was stored (subscription deleted or changed meanwhile)
     */
    @Transactional
    public boolean storeFetched(long subscriptionId, int fetchRevision, List<PayloadDocument> documents,
            boolean keepSources, CalendarSnapshot snapshot, String etag, String lastModified, Instant now) {
        if (!lockRevision(subscriptionId, fetchRevision)) {
            return false;
        }
        jdbc.update("DELETE FROM calendar_document WHERE subscription_id = ?", subscriptionId);
        jdbc.withConnection(connection -> {
            try (PreparedStatement insert = connection.prepareStatement("INSERT INTO calendar_document "
                    + "(subscription_id, position, source, etag, ics) VALUES (?, ?, ?, ?, ?)")) {
                int position = 0;
                for (PayloadDocument document : documents) {
                    insert.setLong(1, subscriptionId);
                    insert.setInt(2, position++);
                    insert.setString(3, keepSources && document.source() != null ? cut(document.source(), 4096) : "");
                    insert.setString(4, document.etag() == null ? "" : cut(document.etag(), 512));
                    insert.setString(5, storable(document.ics()));
                    insert.executeUpdate();
                }
            }
            return null;
        });
        replaceEvents(subscriptionId, snapshot);
        upsertState(subscriptionId);
        jdbc.update("UPDATE calendar_fetch_state SET etag = ?, last_modified = ?, last_attempt_ms = ?, "
                + "last_success_ms = ?, consecutive_failures = 0, data_fetched_ms = ? WHERE subscription_id = ?",
                cut(etag, 512), cut(lastModified, 100), now.toEpochMilli(), now.toEpochMilli(),
                snapshot.fetchedAt().toEpochMilli(), subscriptionId);
        storeExpansionState(subscriptionId, snapshot);
        return true;
    }

    /**
     * Stores a new expansion of the stored documents (new window, or the source answered 304).
     *
     * @param successAt when the source confirmed the data (304), or {@code null} for a plain re-expansion
     */
    @Transactional
    public boolean storeExpanded(long subscriptionId, int fetchRevision, CalendarSnapshot snapshot, Instant successAt) {
        if (!lockRevision(subscriptionId, fetchRevision)) {
            return false;
        }
        replaceEvents(subscriptionId, snapshot);
        upsertState(subscriptionId);
        storeExpansionState(subscriptionId, snapshot);
        if (successAt != null) {
            recordSuccessColumns(subscriptionId, successAt);
        }
        return true;
    }

    /**
     * A successful fetch that changed nothing (304) while the stored window is still current. Only if the
     * source is still the one that was fetched ({@code fetchRevision}): a 304 of the old URL must not mark
     * a new URL as fetched.
     *
     * @return {@code false} if nothing was recorded (subscription deleted or its source changed meanwhile)
     */
    @Transactional
    public boolean recordUnchanged(long subscriptionId, int fetchRevision, String etag, String lastModified,
            Instant now) {
        if (!lockRevision(subscriptionId, fetchRevision)) {
            return false;
        }
        upsertState(subscriptionId);
        recordSuccessColumns(subscriptionId, now);
        jdbc.update("UPDATE calendar_fetch_state SET etag = ?, last_modified = ? WHERE subscription_id = ?",
                cut(etag, 512), cut(lastModified, 100), subscriptionId);
        return true;
    }

    /**
     * A failed attempt; the stored data stays. Only if the source is still the one that was fetched: a
     * failure of the old URL must neither be shown for nor delay (backoff) the new one.
     *
     * @return {@code false} if nothing was recorded
     */
    @Transactional
    public boolean recordFailure(long subscriptionId, int fetchRevision, String code, String message, Instant now) {
        if (!lockRevision(subscriptionId, fetchRevision)) {
            return false;
        }
        upsertState(subscriptionId);
        jdbc.update("UPDATE calendar_fetch_state SET last_attempt_ms = ?, last_failure_ms = ?, last_error = ?, "
                + "last_error_code = ?, consecutive_failures = consecutive_failures + 1 WHERE subscription_id = ?",
                now.toEpochMilli(), now.toEpochMilli(), cut(message, 400), cut(code, 32), subscriptionId);
        return true;
    }

    /**
     * Forgets the cached data and validators of a subscription whose source changed (other URL, kind or
     * credentials): the old events must not be shown as the new calendar's.
     */
    @Transactional
    public void clearData(long subscriptionId) {
        jdbc.update("DELETE FROM calendar_event WHERE subscription_id = ?", subscriptionId);
        jdbc.update("DELETE FROM calendar_document WHERE subscription_id = ?", subscriptionId);
        jdbc.update("DELETE FROM calendar_fetch_state WHERE subscription_id = ?", subscriptionId);
    }

    private void recordSuccessColumns(long subscriptionId, Instant at) {
        jdbc.update("UPDATE calendar_fetch_state SET last_attempt_ms = ?, last_success_ms = ?, "
                + "consecutive_failures = 0 WHERE subscription_id = ?", at.toEpochMilli(), at.toEpochMilli(),
                subscriptionId);
    }

    private void storeExpansionState(long subscriptionId, CalendarSnapshot snapshot) {
        ExpansionWindow window = snapshot.window();
        JsonArrayBuilder problems = Json.createArrayBuilder();
        snapshot.problems().stream().limit(MAX_STORED_PROBLEMS)
                .map(problem -> cut(problemText(problem), 300)).forEach(problems::add);
        jdbc.update("UPDATE calendar_fetch_state SET window_first_day = ?, window_days = ?, window_zone = ?, "
                + "event_count = ?, problem_count = ?, problems = ? WHERE subscription_id = ?",
                window.firstDay(), (int) (window.endDay().toEpochDay() - window.firstDay().toEpochDay()),
                window.zone().getId(), snapshot.events().size(), snapshot.problems().size(),
                problems.build().toString(), subscriptionId);
    }

    /** Problem text for the UI: UID and message, never the source (a feed URL is a secret). */
    private static String problemText(FeedProblem problem) {
        return problem.uid().isEmpty() ? problem.message() : problem.message() + " (UID " + cut(problem.uid(), 60) + ")";
    }

    private void replaceEvents(long subscriptionId, CalendarSnapshot snapshot) {
        jdbc.update("DELETE FROM calendar_event WHERE subscription_id = ?", subscriptionId);
        jdbc.withConnection(connection -> {
            insertEvents(connection, subscriptionId, snapshot.events());
            return null;
        });
    }

    private static void insertEvents(Connection connection, long subscriptionId, List<CalendarEvent> events)
            throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO calendar_event (subscription_id, seq, "
                + "uid, recurrence_id, title, location, all_day, start_ms, end_ms, start_date, end_date) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            int seq = 0;
            int pending = 0;
            for (CalendarEvent event : events) {
                insert.setLong(1, subscriptionId);
                insert.setInt(2, seq++);
                insert.setString(3, cut(event.uid(), 1024));
                insert.setString(4, cut(event.recurrence().recurrenceId(), 64));
                insert.setString(5, cut(event.title(), 2048));
                insert.setString(6, cut(event.location(), 2048));
                insert.setBoolean(7, event.allDay());
                insert.setLong(8, event.start().toInstant().toEpochMilli());
                insert.setLong(9, event.end().toInstant().toEpochMilli());
                if (event.allDay()) {
                    insert.setObject(10, event.startDate());
                    insert.setObject(11, event.endDate());
                } else {
                    insert.setNull(10, Types.DATE);
                    insert.setNull(11, Types.DATE);
                }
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
    }

    /** Locks the subscription row and checks its revision; false if it is gone or changed. */
    private boolean lockRevision(long subscriptionId, int fetchRevision) {
        Optional<Integer> revision = jdbc.queryOne(
                "SELECT fetch_revision FROM calendar_subscription WHERE id = ? FOR UPDATE",
                rows -> rows.getInt(1), subscriptionId);
        return revision.isPresent() && revision.get() == fetchRevision;
    }

    private void upsertState(long subscriptionId) {
        if (jdbc.update("UPDATE calendar_fetch_state SET subscription_id = subscription_id WHERE subscription_id = ?",
                subscriptionId) == 0) {
            jdbc.update("INSERT INTO calendar_fetch_state (subscription_id) VALUES (?)", subscriptionId);
        }
    }

    // ---- persons ------------------------------------------------------------------------

    /** How many subscriptions a person owns. */
    public int ownedBy(long personId) {
        return jdbc.queryOne("SELECT COUNT(*) FROM calendar_subscription WHERE owner_person_id = ?",
                rows -> rows.getInt(1), personId).orElse(0);
    }

    /** Makes the person's subscriptions shared; joins the caller's transaction. @return how many */
    public int releaseOwner(long personId, Instant now) {
        return jdbc.update("UPDATE calendar_subscription SET owner_person_id = NULL, updated_ms = ? "
                + "WHERE owner_person_id = ?", now.toEpochMilli(), personId);
    }

    // ---- mapping ------------------------------------------------------------------------

    private static final String STATE_COLUMNS = "f.subscription_id AS state_id, f.etag, f.last_modified, "
            + "f.last_attempt_ms, f.last_success_ms, f.last_failure_ms, f.last_error, f.last_error_code, "
            + "f.consecutive_failures, f.window_first_day, f.window_days, f.window_zone, f.data_fetched_ms, "
            + "f.event_count, f.problem_count, f.problems";

    private static FetchState state(ResultSet rows) throws SQLException {
        rows.getLong("state_id");
        if (rows.wasNull()) {
            return FetchState.NONE;
        }
        ExpansionWindow window = null;
        LocalDate firstDay = rows.getObject("window_first_day", LocalDate.class);
        int days = rows.getInt("window_days");
        String zone = rows.getString("window_zone");
        if (firstDay != null && days > 0 && zone != null) {
            try {
                window = ExpansionWindow.days(firstDay, days, ZoneId.of(zone));
            } catch (DateTimeException e) {
                window = null;
            }
        }
        return new FetchState(rows.getString("etag"), rows.getString("last_modified"), instant(rows, "last_attempt_ms"),
                instant(rows, "last_success_ms"), instant(rows, "last_failure_ms"), rows.getString("last_error"),
                rows.getString("last_error_code"), rows.getInt("consecutive_failures"), window,
                instant(rows, "data_fetched_ms"), rows.getInt("event_count"), rows.getInt("problem_count"),
                problems(rows.getString("problems")));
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

    /**
     * Feed text as PostgreSQL can store it: without U+0000, which {@code text} columns refuse (a feed with a
     * NUL character would otherwise fail every refresh).
     */
    static String storable(String value) {
        return value == null || value.indexOf(0) < 0 ? value : value.replace("\0", "");
    }

    private static String cut(String raw, int max) {
        String value = storable(raw);
        if (value == null) {
            return null;
        }
        if (value.length() <= max) {
            return value;
        }
        int end = max;
        if (Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(0, end);
    }
}
