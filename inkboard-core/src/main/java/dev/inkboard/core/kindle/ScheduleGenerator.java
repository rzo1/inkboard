package dev.inkboard.core.kindle;

import dev.inkboard.core.target.TargetEntity;
import java.time.Instant;

/**
 * Produces the refresh schedule of a target ({@code X-Inkboard-Schedule}). {@link RefreshHintSchedule}
 * derives it from the refresh hint plus the refresh windows the modules contribute (M5: transit windows,
 * dense inside them, sparse outside) and the playlist's page windows with their own refresh interval.
 */
public interface ScheduleGenerator {

    /**
     * The schedule sent at {@code now}: page windows with a date range only appear while their dates are current or
     * coming up ({@link WindowSchedule#HORIZON_DAYS}).
     */
    CronSchedule schedule(TargetEntity target, Instant now);

    /**
     * The refresh interval in seconds that applies at {@code now} ({@code X-Inkboard-Refresh}): the refresh
     * hint, or a shorter interval inside a module's refresh window (inside quiet hours: the time until the next
     * wake-up).
     */
    default int refreshSeconds(TargetEntity target, Instant now) {
        return target.getRefreshSeconds();
    }
}
