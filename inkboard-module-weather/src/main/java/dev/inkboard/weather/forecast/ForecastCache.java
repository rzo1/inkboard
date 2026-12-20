package dev.inkboard.weather.forecast;

import dev.inkboard.weather.station.Station;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * In-memory forecast cache per station, backed by a {@link ForecastStore}, with the refresh/staleness rules of
 * a {@link RefreshPolicy}. A failed refresh never throws and never drops data: the old forecast is kept and
 * reported as {@link ForecastSnapshot.Status#STALE} with its age.
 *
 * <p>Concurrency: the state of a station is an immutable value in a {@code volatile} field.
 * {@link #snapshot(Station)} only reads it and never waits for a refresh (no lock, no network). Refreshes are
 * single-flight per station: the fetch and the store write run under a per-station lock, and the result is
 * swapped in with one volatile write. Every snapshot carries {@link ForecastSnapshot#refreshing()}.
 *
 * <p>When a refresh of the station is already running:
 * <ul>
 *   <li>{@link #refreshIfDue} (the scheduler) returns the current snapshot at once, {@code refreshing = true};
 *   <li>{@link #refresh} (forced, e.g. a "refresh now" button) waits up to {@link #FORCED_REFRESH_WAIT} for the
 *       running refresh to finish and then fetches itself. If the running refresh is still going after that, it
 *       does not wait longer and does not start a second fetch: it marks a <b>pending follow-up</b> (the next
 *       {@link #refreshIfDue} fetches regardless of the policy and the retry back-off, also if the running
 *       refresh fails) and returns an <b>unconfirmed</b> result: {@code refreshing = true} and status
 *       {@link ForecastSnapshot.Status#STALE} instead of FRESH, because the forced call could not confirm the
 *       data. {@link #snapshot} is not affected by this (it reports the policy status).
 * </ul>
 *
 * <p>{@link #refresh} and {@link #refreshIfDue} run the fetch on the calling thread: call them from a
 * background scheduler or an admin action, never from the render path, which uses {@link #snapshot} only.
 */
public final class ForecastCache {

    private static final System.Logger LOG = System.getLogger(ForecastCache.class.getName());

    /** How long a forced {@link #refresh} waits for a refresh that is already running. */
    public static final Duration FORCED_REFRESH_WAIT = Duration.ofSeconds(1);

    private final ForecastSource source;
    private final ForecastStore store;
    private final RefreshPolicy policy;
    private final Clock clock;
    private final ConcurrentMap<String, Entry> entries = new ConcurrentHashMap<>();

    /**
     * @param store may be {@code null} for a purely in-memory cache
     */
    public ForecastCache(ForecastSource source, ForecastStore store, RefreshPolicy policy, Clock clock) {
        this.source = Objects.requireNonNull(source, "source");
        this.store = store;
        this.policy = Objects.requireNonNull(policy, "policy");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public RefreshPolicy policy() {
        return policy;
    }

    /** Current state; never blocks on a running refresh or the network (loads the stored file on first use). */
    public ForecastSnapshot snapshot(Station station) {
        Entry e = entry(station);
        return e.state.snapshot(clock.instant(), e.refreshLock.isLocked());
    }

    /** Whether a refresh of this station is due according to the policy. */
    public boolean refreshDue(Station station) {
        Entry e = entry(station);
        return e.followUp || e.state.refreshDue(clock.instant());
    }

    /** Whether a refresh of this station is running right now. */
    /** When the scheduler fetches this station next at the earliest ({@link RefreshPolicy#nextRefresh}). */
    public Instant nextRefresh(Station station) {
        Entry e = entry(station);
        Instant now = clock.instant();
        return e.followUp ? now : e.state.nextRefresh(now);
    }

    public boolean refreshInProgress(Station station) {
        return entry(station).refreshLock.isLocked();
    }

    /**
     * Refreshes if due (or if a forced refresh left a pending follow-up), then returns the snapshot. Never throws
     * because of fetch failures. If another thread is refreshing this station, returns the current snapshot at
     * once with {@code refreshing = true}.
     */
    public ForecastSnapshot refreshIfDue(Station station) {
        return refresh(station, true);
    }

    /**
     * Refreshes now regardless of the policy, then returns the snapshot. Never throws because of fetch
     * failures. If another refresh is running, see the class comment: waits at most
     * {@link #FORCED_REFRESH_WAIT}, then either fetches itself or returns an unconfirmed snapshot and leaves a
     * pending follow-up.
     */
    public ForecastSnapshot refresh(Station station) {
        return refresh(station, false);
    }

    private ForecastSnapshot refresh(Station station, boolean onlyIfDue) {
        Entry e = entry(station);
        if (!acquire(e, onlyIfDue)) {
            if (onlyIfDue) {
                return e.state.snapshot(clock.instant(), true);
            }
            e.followUp = true;
            return unconfirmed(e.state.snapshot(clock.instant(), true));
        }
        try {
            State before = e.state;
            if (!onlyIfDue || e.followUp || before.refreshDue(clock.instant())) {
                e.followUp = false;
                e.state = fetch(station, before);
            }
        } finally {
            e.refreshLock.unlock();
        }
        return e.state.snapshot(clock.instant(), e.refreshLock.isLocked());
    }

    /** Scheduler: only try. Forced: wait a short, bounded time for a running refresh. */
    private static boolean acquire(Entry e, boolean onlyIfDue) {
        if (e.refreshLock.tryLock()) {
            return true;
        }
        if (onlyIfDue) {
            return false;
        }
        try {
            return e.refreshLock.tryLock(FORCED_REFRESH_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** A forced refresh that could not fetch must not report FRESH. */
    private static ForecastSnapshot unconfirmed(ForecastSnapshot s) {
        if (s.status() != ForecastSnapshot.Status.FRESH) {
            return s;
        }
        return new ForecastSnapshot(s.forecast(), ForecastSnapshot.Status.STALE, s.age(), s.lastAttempt(),
                s.lastError(), s.refreshing(), s.lastFailure());
    }

    /** Runs the fetch (no lock held that readers use) and returns the next state. */
    private State fetch(Station station, State before) {
        Instant attempt = clock.instant();
        CachedForecast fresh;
        try {
            fresh = source.fetch(station, before.cached);
            if (fresh == null) {
                throw new IOException("source returned no forecast");
            }
        } catch (IOException | RuntimeException ex) {
            String error = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            LOG.log(System.Logger.Level.WARNING, "Forecast refresh for station " + station.id()
                    + " failed, keeping " + (before.cached == null ? "no data" : "data fetched at "
                    + before.cached.forecast().fetchedAt()) + ": " + error);
            return new State(before.cached, attempt, true, error, WeatherFailure.of(ex));
        }
        if (store != null) {
            try {
                store.save(fresh);
            } catch (IOException ex) {
                // the memory copy is still good; the file is rewritten on the next refresh
                LOG.log(System.Logger.Level.WARNING, "Cannot store forecast of station " + station.id() + ": " + ex);
            }
        }
        return new State(fresh, attempt, false, null, null);
    }

    private Entry entry(Station station) {
        Objects.requireNonNull(station, "station");
        return entries.computeIfAbsent(station.id(), id -> new Entry(store == null ? null : store.load(id).orElse(null)));
    }

    private final class Entry {
        final ReentrantLock refreshLock = new ReentrantLock();
        volatile State state;
        /** A forced refresh found a running one and gave up waiting: fetch on the next refreshIfDue. */
        volatile boolean followUp;

        Entry(CachedForecast loaded) {
            state = new State(loaded, null, false, null, null);
        }
    }

    /** Immutable state of one station. */
    private final class State {
        final CachedForecast cached;
        final Instant lastAttempt;
        final boolean lastAttemptFailed;
        final String lastError;
        final WeatherFailure lastFailure;

        State(CachedForecast cached, Instant lastAttempt, boolean lastAttemptFailed, String lastError,
                WeatherFailure lastFailure) {
            this.cached = cached;
            this.lastAttempt = lastAttempt;
            this.lastAttemptFailed = lastAttemptFailed;
            this.lastError = lastError;
            this.lastFailure = lastFailure;
        }

        boolean refreshDue(Instant now) {
            Instant lastSuccess = cached == null ? null : cached.forecast().fetchedAt();
            return policy.refreshDue(lastSuccess, lastAttempt, lastAttemptFailed, now);
        }

        Instant nextRefresh(Instant now) {
            Instant lastSuccess = cached == null ? null : cached.forecast().fetchedAt();
            return policy.nextRefresh(lastSuccess, lastAttempt, lastAttemptFailed, now);
        }

        ForecastSnapshot snapshot(Instant now, boolean refreshing) {
            if (cached == null) {
                return new ForecastSnapshot(Optional.empty(), ForecastSnapshot.Status.MISSING, null, lastAttempt,
                        lastError, refreshing, lastFailure);
            }
            Forecast f = cached.forecast();
            Duration age = Duration.between(f.fetchedAt(), now);
            if (age.isNegative()) {
                age = Duration.ZERO;
            }
            boolean stale = policy.isStale(f, lastAttemptFailed, now);
            return new ForecastSnapshot(Optional.of(f),
                    stale ? ForecastSnapshot.Status.STALE : ForecastSnapshot.Status.FRESH, age, lastAttempt,
                    lastError, refreshing, lastFailure);
        }
    }
}
