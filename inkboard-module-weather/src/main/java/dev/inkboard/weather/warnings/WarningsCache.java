package dev.inkboard.weather.warnings;

import dev.inkboard.weather.forecast.WeatherFailure;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Warnings per location in memory, backed by {@link WarningsStore} files.
 *
 * <ul>
 *   <li>{@link #state} is the render path: an immutable {@link WarningsState} from memory, on the first use of a
 *       location after a start from its cache file (local, no network). It takes no lock that a fetch holds.</li>
 *   <li>{@link #refresh} fetches on the calling thread (the background scheduler only, which runs one round at a
 *       time), holding no lock while the network call runs; the new state replaces the old one in one step. A
 *       failure keeps the last successful data and records the error.</li>
 * </ul>
 */
public final class WarningsCache {

    private static final System.Logger LOG = System.getLogger(WarningsCache.class.getName());

    private final WarningsSource source;
    private final WarningsStore store;
    private final Clock clock;
    private final ConcurrentMap<LocationKey, WarningsState> states = new ConcurrentHashMap<>();

    /** @param store {@code null}: memory only (tests) */
    public WarningsCache(WarningsSource source, WarningsStore store, Clock clock) {
        this.source = Objects.requireNonNull(source, "source");
        this.store = store;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Render path: never fetches, never waits for a fetch. */
    public WarningsState state(LocationKey location) {
        Objects.requireNonNull(location, "location");
        WarningsState state = states.get(location);
        if (state != null) {
            return state;
        }
        WarningsState loaded = store == null ? WarningsState.EMPTY
                : store.load(location).map(WarningsState::of).orElse(WarningsState.EMPTY);
        WarningsState raced = states.putIfAbsent(location, loaded);
        return raced != null ? raced : loaded;
    }

    /**
     * Due when nothing was attempted since the start and the cached data (if any) is at least {@code interval} old,
     * or the last attempt is at least {@code interval} ago.
     */
    public boolean isDue(LocationKey location, Duration interval, Instant now) {
        return !nextAttempt(location, interval, now).isAfter(now);
    }

    /** When {@link #isDue} turns true: {@code now} if nothing is known, else the base plus the interval. */
    public Instant nextAttempt(LocationKey location, Duration interval, Instant now) {
        WarningsState state = state(location);
        Instant base = state.lastAttempt() != null ? state.lastAttempt() : state.fetchedAt();
        return base == null ? now : base.plus(interval);
    }

    /** Background only: fetches now and returns the new state. */
    public WarningsState refresh(LocationKey location) {
        WarningsState before = state(location);
        Instant attempt = clock.instant();
        WarningsState after;
        try {
            WarningSet set = source.fetch(location);
            if (set == null) {
                throw new IOException("source returned no warnings");
            }
            if (store != null) {
                try {
                    store.save(location, set);
                } catch (IOException e) {
                    // the memory copy is good; the file is rewritten by the next fetch
                    LOG.log(System.Logger.Level.WARNING, "Cannot store warnings of " + location.id() + ": " + e);
                }
            }
            after = new WarningsState(Optional.of(set), attempt, null, null);
        } catch (IOException | RuntimeException | StackOverflowError e) {
            // StackOverflowError: a parser recursing on a hostile body; the thread is usable again after unwinding
            String error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            LOG.log(System.Logger.Level.WARNING, "Warnings refresh for " + location.id() + " failed, keeping "
                    + (before.data().isEmpty() ? "no data" : "data fetched at " + before.fetchedAt()) + ": " + error);
            after = new WarningsState(before.data(), attempt, error, WeatherFailure.of(e));
        }
        states.put(location, after);
        return after;
    }
}
