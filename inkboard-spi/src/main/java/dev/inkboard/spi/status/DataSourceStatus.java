package dev.inkboard.spi.status;

import dev.inkboard.spi.LocalizedText;
import java.time.Instant;

/**
 * Where modules record the outcome of fetching their external data (calendar, weather, transit),
 * for the status page of the web UI: per data source the last successful fetch and the last error.
 * Implemented by the core; modules inject it. Thread-safe.
 *
 * <p>This is about fetching; what a rendered image shows is reported separately through
 * {@code RenderContext.reportData}.
 */
public interface DataSourceStatus {

    /**
     * @param sourceId stable id {@code "<module id>.<name>"}, for example {@code "calendar.sub-1f3a"}
     * @param label    name shown on the status page
     * @param at       when the fetch succeeded
     */
    void recordSuccess(String sourceId, LocalizedText label, Instant at);

    /**
     * @param message short description without secrets (no URLs with credentials, no passwords)
     */
    void recordFailure(String sourceId, LocalizedText label, Instant at, String message);

    /**
     * Like {@link #recordFailure(String, LocalizedText, Instant, String)} with a message in the UI
     * languages (e.g. "Server nicht erreichbar" / "Server not reachable") and an optional technical
     * detail (English, e.g. the exception text), which the status page shows in addition.
     */
    default void recordFailure(String sourceId, LocalizedText label, Instant at, LocalizedText message,
            String detail) {
        String english = message.get(java.util.Locale.ENGLISH);
        recordFailure(sourceId, label, at, detail == null || detail.isBlank() ? english : english + " (" + detail + ")");
    }

    /**
     * When the source is fetched next at the earliest, as far as the module's schedule knows it (interval or retry
     * back-off after a failure), for the "next fetch" column of the status page. Only updates a source that already
     * has an entry (a success or a failure was recorded), so a late call cannot bring back a removed source.
     * {@code null} means "on demand" (for example transit departures, fetched only inside display windows). A time
     * in the past means "due, at the next scheduler tick". The default does nothing.
     */
    default void recordNextAttempt(String sourceId, Instant at) {
    }

    /** Forgets a source that no longer exists (for example a deleted subscription). */
    void remove(String sourceId);
}
