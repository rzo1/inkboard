package dev.inkboard.core.kindle;

/**
 * Rough battery life of a Kindle Paperwhite 3 running kindle-dash with Inkboard's scripts, from the number of wake-ups
 * per day. Pure logic. Every constant is an <b>assumption</b> (documented in guide/kindle.md, "Refresh and battery life"), to
 * be replaced by a measurement on a real device:
 *
 * <ul>
 * <li>{@link #CAPACITY_MAH}: the PW3 battery (MC-265360) is rated 1420 mAh; {@link #USABLE_FRACTION} of it is used
 *     (the Kindle shuts down before 0 %, and the cell ages);</li>
 * <li>{@link #SUSPEND_MA}: suspend to RAM with Wi-Fi off and the e-ink panel holding its image (no power needed). Amazon
 *     rates the PW3 at about six weeks with 30 min reading a day and Wi-Fi off, which leaves well under 1 mA for the
 *     rest of the day; 1 mA (24 mAh a day) is the conservative round value;</li>
 * <li>{@link #AWAKE_MA}: average while awake with Wi-Fi associating and transferring, CPU in {@code powersave}, one
 *     e-ink update included;</li>
 * <li>{@link #AWAKE_SECONDS}: one wake-up with the generated scripts: resume about 1 s, Wi-Fi association and DHCP
 *     about 5 s, the fetch about 2 s (shell, telemetry, render on the server, about 100 KB over Wi-Fi), {@code eips}
 *     about 1 s, the abort window {@code ABORT_WINDOW=3} s (env.sh); {@link #AWAKE_SECONDS_UPSTREAM} is the same with
 *     kindle-dash's fixed 10 s pause (M8 and earlier).</li>
 * </ul>
 */
public final class BatteryEstimate {

    public static final double CAPACITY_MAH = 1420;
    public static final double USABLE_FRACTION = 0.9;
    public static final double SUSPEND_MA = 1.0;
    public static final double AWAKE_MA = 150;
    public static final int AWAKE_SECONDS = 12;
    public static final int AWAKE_SECONDS_UPSTREAM = 20;

    private BatteryEstimate() {
    }

    /** Charge used per day in mAh. */
    public static double mahPerDay(double wakesPerDay, int awakeSeconds) {
        double awakeHours = wakesPerDay * awakeSeconds / 3600.0;
        return (24 - awakeHours) * SUSPEND_MA + awakeHours * AWAKE_MA;
    }

    /** Days from a full charge until the battery is empty. */
    public static double days(double wakesPerDay, int awakeSeconds) {
        return CAPACITY_MAH * USABLE_FRACTION / mahPerDay(wakesPerDay, awakeSeconds);
    }

    /**
     * The refresh plan of a target for the admin API: {@code {schedule, wakesPerDay, awakeSecondsPerWake,
     * batteryDays}}, the wake-ups counted on the device's evaluation of the schedule for the 7 days after {@code now}.
     */
    public static jakarta.json.JsonObjectBuilder plan(CronSchedule schedule, java.time.ZoneId zone,
            java.time.Instant now) {
        double wakes = RefreshHintSchedule.wakesPerDay(schedule, zone, now);
        return jakarta.json.Json.createObjectBuilder()
                .add("schedule", schedule.header())
                .add("wakesPerDay", Math.round(wakes * 10) / 10.0)
                .add("awakeSecondsPerWake", AWAKE_SECONDS)
                .add("batteryDays", (int) Math.floor(days(wakes)));
    }

    /** {@link #days(double, int)} with the generated scripts' {@link #AWAKE_SECONDS}. */
    public static double days(double wakesPerDay) {
        return days(wakesPerDay, AWAKE_SECONDS);
    }
}
