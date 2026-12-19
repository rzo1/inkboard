package dev.inkboard.transit.cache;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Token bucket: holds up to {@code capacity} tokens, refills {@code refillTokens} per {@code refillPeriod}
 * continuously, starts full. Thread-safe.
 */
public final class TokenBucket {

    private final double capacity;
    private final double tokensPerNano;
    private final Clock clock;
    private final long refillPeriodNanos;
    private final LongSupplier nanoTime;
    private double tokens;
    private Instant last;
    private long lastStepCredit;

    public TokenBucket(int capacity, int refillTokens, Duration refillPeriod, Clock clock) {
        this(capacity, refillTokens, refillPeriod, clock, System::nanoTime);
    }

    /** @param nanoTime monotonic time source (tests) */
    TokenBucket(int capacity, int refillTokens, Duration refillPeriod, Clock clock, LongSupplier nanoTime) {
        if (capacity < 1 || refillTokens < 1) {
            throw new IllegalArgumentException("capacity and refillTokens must be at least 1");
        }
        if (refillPeriod == null || refillPeriod.isZero() || refillPeriod.isNegative()) {
            throw new IllegalArgumentException("refillPeriod must be positive");
        }
        this.capacity = capacity;
        this.tokensPerNano = refillTokens / (double) refillPeriod.toNanos();
        this.clock = Objects.requireNonNull(clock, "clock");
        this.tokens = capacity;
        this.last = clock.instant();
        this.refillPeriodNanos = refillPeriod.toNanos();
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
        this.lastStepCredit = nanoTime.getAsLong() - refillPeriodNanos;
    }

    /** Takes one token if available. */
    public synchronized boolean tryAcquire() {
        refill();
        if (tokens >= 1.0) {
            tokens -= 1.0;
            return true;
        }
        return false;
    }

    /** Currently available whole tokens. */
    public synchronized int available() {
        refill();
        return (int) Math.floor(tokens);
    }

    private void refill() {
        Instant now = clock.instant();
        if (now.isAfter(last)) {
            long nanos = Duration.between(last, now).toNanos();
            tokens = Math.min(capacity, tokens + nanos * tokensPerNano);
            last = now;
        } else if (now.isBefore(last)) {
            // Wall clock stepped back: re-anchor, so refilling continues at the normal rate from here instead of
            // waiting until the clock has caught up. The real time that passed is unknown; a step back is credited
            // with a full bucket at most once per refill period of *monotonic* time, so a jittering clock cannot
            // bypass the limit (worst case: capacity extra tokens per refill period).
            long mono = nanoTime.getAsLong();
            if (mono - lastStepCredit >= refillPeriodNanos) {
                tokens = capacity;
                lastStepCredit = mono;
            }
            last = now;
        }
    }
}
