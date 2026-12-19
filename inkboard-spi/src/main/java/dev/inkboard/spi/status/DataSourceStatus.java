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

    /** Forgets a source that no longer exists (for example a deleted subscription). */
    void remove(String sourceId);
}
