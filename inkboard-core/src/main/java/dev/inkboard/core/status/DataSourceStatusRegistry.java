package dev.inkboard.core.status;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.status.DataSourceStatus;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory implementation of {@link DataSourceStatus}. Deliberately not persisted: after a
 * restart every source fetches again within its refresh interval, and the status page then shows
 * "not fetched yet since the start".
 */
@ApplicationScoped
public class DataSourceStatusRegistry implements DataSourceStatus {

    /** Longest stored error message. */
    static final int MAX_MESSAGE_LENGTH = 300;

    /**
     * @param lastSuccess  last successful fetch, or {@code null}
     * @param lastFailure  last failed fetch, or {@code null}
     * @param lastError    message of the last failure (technical, English), or {@code null}
     * @param lastErrorText localized message of the last failure, or {@code null} if the module gave only text
     * @param nextAttempt  when the module fetches the source next at the earliest, or {@code null} (on demand or
     *                     not reported)
     */
    public record Entry(String sourceId, LocalizedText label, Instant lastSuccess, Instant lastFailure,
            String lastError, LocalizedText lastErrorText, Instant nextAttempt) {
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    @Override
    public void recordSuccess(String sourceId, LocalizedText label, Instant at) {
        Objects.requireNonNull(at, "at");
        entries.compute(requireId(sourceId), (id, old) -> new Entry(id, label,
                at, old == null ? null : old.lastFailure(), old == null ? null : old.lastError(),
                old == null ? null : old.lastErrorText(), old == null ? null : old.nextAttempt()));
    }

    @Override
    public void recordFailure(String sourceId, LocalizedText label, Instant at, String message) {
        Objects.requireNonNull(at, "at");
        String text = message == null || message.isBlank() ? "unknown error" : message.strip();
        String shortened = text.length() > MAX_MESSAGE_LENGTH ? text.substring(0, MAX_MESSAGE_LENGTH) + "…" : text;
        entries.compute(requireId(sourceId), (id, old) -> new Entry(id, label,
                old == null ? null : old.lastSuccess(), at, shortened, null, old == null ? null : old.nextAttempt()));
    }

    @Override
    public void recordFailure(String sourceId, LocalizedText label, Instant at, LocalizedText message, String detail) {
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(message, "message");
        String text = detail == null || detail.isBlank() ? message.get(java.util.Locale.ENGLISH) : detail.strip();
        String shortened = text.length() > MAX_MESSAGE_LENGTH ? text.substring(0, MAX_MESSAGE_LENGTH) + "…" : text;
        entries.compute(requireId(sourceId), (id, old) -> new Entry(id, label,
                old == null ? null : old.lastSuccess(), at, shortened, message, old == null ? null : old.nextAttempt()));
    }

    /** Updates only an existing entry: a late call after {@link #remove} must not bring the source back. */
    @Override
    public void recordNextAttempt(String sourceId, Instant at) {
        entries.computeIfPresent(requireId(sourceId), (id, old) -> new Entry(id, old.label(), old.lastSuccess(),
                old.lastFailure(), old.lastError(), old.lastErrorText(), at));
    }

    @Override
    public void remove(String sourceId) {
        entries.remove(sourceId);
    }

    /** All sources, ordered by id. */
    public List<Entry> entries() {
        return entries.values().stream().sorted(Comparator.comparing(Entry::sourceId)).toList();
    }

    private static String requireId(String sourceId) {
        if (sourceId == null || sourceId.isBlank() || sourceId.length() > 200) {
            throw new IllegalArgumentException("Invalid data source id");
        }
        return sourceId;
    }
}
