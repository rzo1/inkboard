package dev.inkboard.core.target;

import java.time.Duration;

/**
 * Fixed rules for device telemetry and the target status. Constants on purpose: they describe the device and the fetch script shipped with this version of
 * Inkboard, not something a household would tune.
 */
public final class TelemetryPolicy {

    /** A battery sample is written at most this often per target. */
    public static final Duration SAMPLE_INTERVAL = Duration.ofMinutes(30);

    /** How long battery samples are kept. */
    public static final Duration HISTORY = Duration.ofDays(7);

    /**
     * How late a device may come after its expected wake-up: with {@code sched=1} after the next
     * schedule match following its last fetch, otherwise after the refresh hint (there at least
     * this, or half the interval if that is longer). The device wakes at the cron minute (it
     * subtracts its cycle time and adds a 2 s margin); normal worst case 15 s, Wi-Fi fast-fail worst
     * case 109 s; 120 s covers both.
     */
    public static final Duration SCHEDULED_WAKE_LATENCY = Duration.ofSeconds(120);

    /** Seen within refresh interval + this grace (at least): online. The same constant as with a schedule. */
    public static final Duration ONLINE_GRACE_MIN = SCHEDULED_WAKE_LATENCY;

    /** Not seen for this many refresh intervals (and at least {@link #OFFLINE_AFTER_MIN}): offline. */
    public static final int OFFLINE_AFTER_INTERVALS = 4;

    /** Lower bound for "offline", so short refresh intervals do not flap between late and offline. */
    public static final Duration OFFLINE_AFTER_MIN = Duration.ofMinutes(30);

    /** Battery at or below this level and not charging: flag {@code BATTERY_LOW}. */
    public static final int BATTERY_LOW_PERCENT = 20;

    /**
     * {@code INKBOARD_SCRIPT_VERSION}: version of the Kindle fetch script that this server expects
     * (generated in M8). A device that reports a lower {@code script} gets the flag
     * {@code SCRIPT_OUTDATED}; a device that reports none is not flagged (older or third-party
     * scripts cannot be told apart from a missing parameter). Version 2 (M9): battery-first env.sh
     * (abort window, retries) and dash.sh (short abort window, long one after start and while charging).
     */
    public static final int INKBOARD_SCRIPT_VERSION = 2;


    private TelemetryPolicy() {
    }
}
