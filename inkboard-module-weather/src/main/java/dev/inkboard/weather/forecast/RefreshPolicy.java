package dev.inkboard.weather.forecast;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * When to refresh a forecast and when cached data counts as stale.
 *
 * <p>MOSMIX_L is issued four times a day (03, 09, 15, 21 UTC) and appears on opendata about 1-1.5 h later;
 * conditional requests make an hourly check cheap (HTTP 304).
 *
 * @param refreshInterval   regular refresh interval after a successful fetch, 1 to 3 hours
 * @param retryAfterFailure earlier retry after a failed fetch, at most {@code refreshInterval}
 * @param staleAfter        data older than this (since {@link Forecast#fetchedAt()}) is stale even if the last
 *                          attempt did not fail, at least {@code refreshInterval}
 */
public record RefreshPolicy(Duration refreshInterval, Duration retryAfterFailure, Duration staleAfter) {

    public static final Duration MIN_INTERVAL = Duration.ofHours(1);
    public static final Duration MAX_INTERVAL = Duration.ofHours(3);
    public static final Duration DEFAULT_RETRY_AFTER_FAILURE = Duration.ofMinutes(15);
    /**
     * A MOSMIX_L run is replaced every 6 h and is online about 1-1.5 h after its issue time, so the current
     * run is normally at most about 7.5 h old; older than 12 h means at least one run is missing.
     */
    public static final Duration MAX_RUN_AGE = Duration.ofHours(12);

    public RefreshPolicy {
        Objects.requireNonNull(refreshInterval, "refreshInterval");
        Objects.requireNonNull(retryAfterFailure, "retryAfterFailure");
        Objects.requireNonNull(staleAfter, "staleAfter");
        if (refreshInterval.compareTo(MIN_INTERVAL) < 0 || refreshInterval.compareTo(MAX_INTERVAL) > 0) {
            throw new IllegalArgumentException("refreshInterval must be between 1 and 3 hours: " + refreshInterval);
        }
        if (retryAfterFailure.isNegative() || retryAfterFailure.isZero()
                || retryAfterFailure.compareTo(refreshInterval) > 0) {
            throw new IllegalArgumentException("retryAfterFailure must be in (0, refreshInterval]: " + retryAfterFailure);
        }
        if (staleAfter.compareTo(refreshInterval) < 0) {
            throw new IllegalArgumentException("staleAfter must be >= refreshInterval: " + staleAfter);
        }
    }

    /** Hourly refresh, retry after 15 min, stale after 3 h. */
    public static RefreshPolicy defaults() {
        return of(MIN_INTERVAL);
    }

    /** Policy for an interval (1-3 h): retry after min(15 min, interval), stale after interval + 2 h. */
    public static RefreshPolicy of(Duration refreshInterval) {
        Objects.requireNonNull(refreshInterval, "refreshInterval");
        Duration retry = DEFAULT_RETRY_AFTER_FAILURE.compareTo(refreshInterval) < 0
                ? DEFAULT_RETRY_AFTER_FAILURE : refreshInterval;
        return new RefreshPolicy(refreshInterval, retry, refreshInterval.plusHours(2));
    }

    /**
     * Whether a fetch is due.
     *
     * @param lastSuccess       time of the last successful fetch ({@code fetchedAt}), {@code null} if none
     * @param lastAttempt       time of the last attempt (successful or not), {@code null} if none
     * @param lastAttemptFailed whether that last attempt failed
     * @param now               current time
     */
    public boolean refreshDue(Instant lastSuccess, Instant lastAttempt, boolean lastAttemptFailed, Instant now) {
        return !nextRefresh(lastSuccess, lastAttempt, lastAttemptFailed, now).isAfter(now);
    }

    /**
     * When the next fetch is due (the rule of {@link #refreshDue}: due exactly when the result is not after
     * {@code now}). {@code now} when nothing was fetched yet or the clock jumped backwards; after a failure the
     * last attempt plus {@link #retryAfterFailure}; else the last success plus {@link #refreshInterval}. For the
     * status page ("next fetch").
     */
    public Instant nextRefresh(Instant lastSuccess, Instant lastAttempt, boolean lastAttemptFailed, Instant now) {
        Objects.requireNonNull(now, "now");
        if (lastSuccess == null && lastAttempt == null) {
            return now;
        }
        if (lastAttemptFailed && lastAttempt != null) {
            // a clock that jumped backwards must not suppress retries for as long as it is behind
            if (now.isBefore(lastAttempt.minus(retryAfterFailure))) {
                return now;
            }
            return lastAttempt.plus(retryAfterFailure);
        }
        Instant reference = lastSuccess != null ? lastSuccess : lastAttempt;
        // a clock that jumped backwards must not suppress refreshes for long
        if (now.isBefore(reference.minus(retryAfterFailure))) {
            return now;
        }
        return reference.plus(refreshInterval);
    }

    /**
     * Whether data fetched at {@code fetchedAt} is stale at {@code now}, given the outcome of the last attempt.
     * Looks at the fetch only; {@link #isStale(Forecast, boolean, Instant)} also checks the forecast run.
     */
    public boolean isStale(Instant fetchedAt, boolean lastAttemptFailed, Instant now) {
        return lastAttemptFailed || Duration.between(fetchedAt, now).compareTo(staleAfter) > 0;
    }

    /**
     * Whether a forecast is stale at {@code now}: the fetch is stale (see above), or the run itself is old
     * although every HTTP 304 confirmed it (DWD stopped publishing new runs): issued more than
     * {@link #MAX_RUN_AGE} ago, or its last step lies in the past.
     */
    public boolean isStale(Forecast forecast, boolean lastAttemptFailed, Instant now) {
        return isStale(forecast.fetchedAt(), lastAttemptFailed, now)
                || Duration.between(forecast.issueTime(), now).compareTo(MAX_RUN_AGE) > 0
                || forecast.validUntil().isBefore(now);
    }
}
