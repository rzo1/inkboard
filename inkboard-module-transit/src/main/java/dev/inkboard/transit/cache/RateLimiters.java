package dev.inkboard.transit.cache;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One {@link TokenBucket} per provider id. Default: burst of 6 requests, then 6 per minute per provider, far below
 * the DB OpenBoards limit of 10 per second; keeps us polite towards the key-less EFA endpoints. In the departure
 * cache this is the <em>interactive</em> budget (render-triggered refreshes, previews); the background prefetch has
 * its own ({@link DepartureCache#PREFETCH_BUDGET}), so neither can starve the other.
 */
public final class RateLimiters {

    public static final int DEFAULT_CAPACITY = 6;
    public static final int DEFAULT_REFILL = 6;
    public static final Duration DEFAULT_PERIOD = Duration.ofMinutes(1);

    private final Clock clock;
    private final int capacity;
    private final int refill;
    private final Duration period;
    private final Map<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    public RateLimiters(Clock clock, int capacity, int refill, Duration period) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.capacity = capacity;
        this.refill = refill;
        this.period = period;
        new TokenBucket(capacity, refill, period, clock); // validates the parameters eagerly
    }

    public static RateLimiters withDefaults(Clock clock) {
        return new RateLimiters(clock, DEFAULT_CAPACITY, DEFAULT_REFILL, DEFAULT_PERIOD);
    }

    public boolean tryAcquire(String providerId) {
        return buckets.computeIfAbsent(providerId, id -> new TokenBucket(capacity, refill, period, clock))
                .tryAcquire();
    }
}
