package dev.inkboard.weather.service;

import dev.inkboard.spi.settings.SettingsStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.Optional;

/**
 * The functional settings of the warnings, in the database (core settings, key prefix {@code weather.warnings.}),
 * edited in the web UI: the refresh interval per location, {@value #MIN_MINUTES}-{@value #MAX_MINUTES} minutes,
 * default {@value #DEFAULT_MINUTES}. The data counts as stale after three intervals (at least 30 minutes).
 */
@ApplicationScoped
public class WarningsSettings {

    static final String INTERVAL_KEY = "weather.warnings.intervalMinutes";
    public static final int DEFAULT_MINUTES = 10;
    public static final int MIN_MINUTES = 10;
    public static final int MAX_MINUTES = 60;

    private static final System.Logger LOG = System.getLogger(WarningsSettings.class.getName());

    @Inject
    private SettingsStore settings;

    /** The last value read or written, for the render path (no database access there). */
    private volatile int cachedMinutes = DEFAULT_MINUTES;

    /** The stored interval (database read; also updates {@link #cachedInterval()}); the default if none is stored, the value is invalid or the database fails. */
    public int intervalMinutes() {
        Optional<String> stored;
        try {
            stored = settings.get(INTERVAL_KEY);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Cannot read " + INTERVAL_KEY + ", using the default: " + e);
            return DEFAULT_MINUTES;
        }
        int minutes = stored.map(WarningsSettings::parse).orElse(DEFAULT_MINUTES);
        cachedMinutes = minutes;
        return minutes;
    }

    /** The interval as last read by the scheduler or saved in the UI; never touches the database (render path). */
    public Duration cachedInterval() {
        return Duration.ofMinutes(cachedMinutes);
    }

    public Duration interval() {
        return Duration.ofMinutes(intervalMinutes());
    }

    /** @throws IllegalArgumentException if out of range */
    public void setIntervalMinutes(int minutes) {
        if (!valid(minutes)) {
            throw new IllegalArgumentException("interval must be between " + MIN_MINUTES + " and " + MAX_MINUTES);
        }
        settings.put(INTERVAL_KEY, Integer.toString(minutes));
        cachedMinutes = minutes;
    }

    public static boolean valid(int minutes) {
        return minutes >= MIN_MINUTES && minutes <= MAX_MINUTES;
    }

    /** Three intervals, at least 30 minutes. */
    public static Duration staleAfter(Duration interval) {
        Duration three = interval.multipliedBy(3);
        return three.compareTo(Duration.ofMinutes(30)) < 0 ? Duration.ofMinutes(30) : three;
    }

    static int parse(String value) {
        try {
            int minutes = Integer.parseInt(value.strip());
            return valid(minutes) ? minutes : DEFAULT_MINUTES;
        } catch (NumberFormatException e) {
            return DEFAULT_MINUTES;
        }
    }
}
