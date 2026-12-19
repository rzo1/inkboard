package dev.inkboard.core.target;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The status of a target as derived from its last fetch. Pure logic, see {@link #of}.
 *
 * @param state          connection state
 * @param batteryLow     the last reported battery level is at or below
 *                       {@link TelemetryPolicy#BATTERY_LOW_PERCENT} and the device was not charging
 * @param scriptOutdated the device reported a fetch script version older than
 *                       {@link TelemetryPolicy#INKBOARD_SCRIPT_VERSION}
 * @param resolutionMismatch the device reported {@code last=size}: it refused the previous image
 *                       because its installed script expects another width/height; it fetches
 *                       (so it looks online) but its screen is frozen until the script is reinstalled
 */
public record TargetStatus(State state, boolean batteryLow, boolean scriptOutdated, boolean resolutionMismatch) {

    public enum State {
        /** Registered, but no device has fetched an image with its token yet. */
        NEVER_SEEN,
        /** Seen within the expected refresh interval plus grace. */
        ONLINE,
        /** Later than expected, but not yet offline. */
        LATE,
        /** Not seen for several refresh intervals. */
        OFFLINE
    }

    public TargetStatus {
        Objects.requireNonNull(state, "state");
    }

    /**
     * @param lastSeen       last fetch with a valid token, or {@code null}
     * @param refreshSeconds the refresh hint of the target (how often the device is expected to fetch)
     * @param battery        last reported battery level, or {@code null}
     * @param charging       last reported charging state, or {@code null}
     * @param script         last reported fetch script version, or {@code null}
     * @param now            the current time
     */
    public static TargetStatus of(Instant lastSeen, int refreshSeconds, Integer battery, Boolean charging,
            Integer script, Instant now) {
        return of(lastSeen, Duration.ofSeconds(Math.max(1, refreshSeconds)), battery, charging, script, now);
    }

    /**
     * A device that follows the server's schedule ({@code sched=1}): online until
     * {@link TelemetryPolicy#SCHEDULED_WAKE_LATENCY} after the expected wake-up (no further grace),
     * offline after {@link #offlineLimit} of the interval from the last fetch to that wake-up.
     *
     * @param expectedAt the next match of the schedule after {@code lastSeen} (as the device computes it)
     */
    public static TargetStatus ofScheduled(Instant lastSeen, Instant expectedAt, Integer battery, Boolean charging,
            Integer script, Instant now) {
        return ofScheduled(lastSeen, expectedAt, Duration.between(lastSeen, expectedAt), battery, charging, script,
                now);
    }

    /**
     * {@link #ofScheduled(Instant, Instant, Integer, Boolean, Integer, Instant)} where the gap to the expected wake-up
     * may be longer than the device's regular interval (quiet hours): offline once {@code expectedAt} is
     * {@link #offlineLimit} of the regular interval minus one interval past, i.e. as many missed wake-ups as without
     * the gap.
     *
     * @param regular the regular interval of the device (at most the gap)
     */
    public static TargetStatus ofScheduled(Instant lastSeen, Instant expectedAt, Duration regular, Integer battery,
            Boolean charging, Integer script, Instant now) {
        TargetStatus status = of(lastSeen, Duration.between(lastSeen, expectedAt), battery, charging, script, now);
        State state;
        if (!now.isAfter(expectedAt.plus(TelemetryPolicy.SCHEDULED_WAKE_LATENCY))) {
            state = State.ONLINE;
        } else {
            Duration gap = Duration.between(lastSeen, expectedAt);
            Duration interval = regular.isNegative() || regular.compareTo(gap) > 0 ? gap : regular;
            Instant offlineAt = expectedAt.plus(offlineLimit(interval)).minus(interval);
            state = now.isAfter(offlineAt) ? State.OFFLINE : State.LATE;
        }
        return new TargetStatus(state, status.batteryLow(), status.scriptOutdated(), false);
    }

    /**
     * A device without the server's schedule: expected {@code expectedInterval} after {@code lastSeen} plus
     * {@code shift} (the rest of the quiet hours the expected time fell into); every threshold moves by the shift.
     */
    public static TargetStatus of(Instant lastSeen, Duration expectedInterval, Duration shift, Integer battery,
            Boolean charging, Integer script, Instant now) {
        Instant shifted = lastSeen == null || shift.isZero() || shift.isNegative() ? lastSeen : lastSeen.plus(shift);
        return of(shifted, expectedInterval, battery, charging, script, now);
    }

    /**
     * @param expectedInterval how long after {@code lastSeen} the next fetch is expected (the refresh
     *                         hint); online within it plus {@link #onlineLimit grace}
     */
    public static TargetStatus of(Instant lastSeen, Duration expectedInterval, Integer battery, Boolean charging,
            Integer script, Instant now) {
        boolean low = battery != null && battery <= TelemetryPolicy.BATTERY_LOW_PERCENT
                && !Boolean.TRUE.equals(charging);
        boolean outdated = script != null && script < TelemetryPolicy.INKBOARD_SCRIPT_VERSION;
        return new TargetStatus(state(lastSeen, expectedInterval, now), low, outdated, false);
    }

    static State state(Instant lastSeen, int refreshSeconds, Instant now) {
        return state(lastSeen, Duration.ofSeconds(Math.max(1, refreshSeconds)), now);
    }

    static State state(Instant lastSeen, Duration refresh, Instant now) {
        if (lastSeen == null) {
            return State.NEVER_SEEN;
        }
        Duration age = Duration.between(lastSeen, now);
        if (age.compareTo(onlineLimit(refresh)) <= 0) {
            // includes a last-seen time slightly in the future (clock adjustments)
            return State.ONLINE;
        }
        return age.compareTo(offlineLimit(refresh)) <= 0 ? State.LATE : State.OFFLINE;
    }

    /** Refresh interval plus half of it, at least {@link TelemetryPolicy#ONLINE_GRACE_MIN}. */
    public static Duration onlineLimit(Duration refresh) {
        Duration grace = refresh.dividedBy(2);
        return refresh.plus(grace.compareTo(TelemetryPolicy.ONLINE_GRACE_MIN) < 0
                ? TelemetryPolicy.ONLINE_GRACE_MIN : grace);
    }

    /** {@link TelemetryPolicy#OFFLINE_AFTER_INTERVALS} refresh intervals, at least {@link TelemetryPolicy#OFFLINE_AFTER_MIN}. */
    public static Duration offlineLimit(Duration refresh) {
        Duration limit = refresh.multipliedBy(TelemetryPolicy.OFFLINE_AFTER_INTERVALS);
        return limit.compareTo(TelemetryPolicy.OFFLINE_AFTER_MIN) < 0 ? TelemetryPolicy.OFFLINE_AFTER_MIN : limit;
    }

    public TargetStatus withResolutionMismatch(boolean mismatch) {
        return new TargetStatus(state, batteryLow, scriptOutdated, mismatch);
    }

    /** Flags as strings for the API: {@code BATTERY_LOW}, {@code SCRIPT_OUTDATED}, {@code RESOLUTION_MISMATCH}. */
    public List<String> flags() {
        List<String> flags = new ArrayList<>();
        if (batteryLow) {
            flags.add("BATTERY_LOW");
        }
        if (scriptOutdated) {
            flags.add("SCRIPT_OUTDATED");
        }
        if (resolutionMismatch) {
            flags.add("RESOLUTION_MISMATCH");
        }
        return flags;
    }
}
