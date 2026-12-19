package dev.inkboard.core.auth;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.OptionalLong;

/**
 * Limits failed logins: per client address and, as a second line against many addresses, in total.
 *
 * <p>A client that failed {@value #MAX_FAILURES_PER_CLIENT} times within the window is refused
 * until its oldest failure leaves the window. {@value #MAX_FAILURES_TOTAL} failures from all clients
 * together only <em>slow down</em> every login attempt ({@link #slowdown()}), they never block: other
 * clients on the LAN must not be able to lock the admin out. A successful login clears the client's
 * failures. Refused attempts do not count and do not check the password, so they cost no hashing.
 * Thread-safe.
 *
 * <p>Callers reserve an attempt with {@link #tryAcquire(String)} <em>before</em> checking the password and
 * settle it with {@link #failed(String)}, {@link #succeeded(String)} or {@link #release(String)}. Attempts
 * still being checked count against the per-client budget together with the recorded failures, so parallel
 * requests cannot all pass the check while the earlier ones are still hashing (check-then-act gap).
 *
 * <p>Caveat: behind Docker's NAT (bridge network with port publishing) every client may appear
 * with the same gateway address; then the per-client limit applies to all of them together.
 * {@code X-Forwarded-For} is only used when it comes from a trusted proxy ({@code TrustedProxies}).
 */
public final class LoginRateLimiter {

    public static final int MAX_FAILURES_PER_CLIENT = 5;
    public static final int MAX_FAILURES_TOTAL = 100;
    public static final Duration WINDOW = Duration.ofMinutes(5);
    /** Added to every login attempt while the total failures are at their limit. */
    public static final Duration GLOBAL_SLOWDOWN = Duration.ofSeconds(1);

    /** Upper bound of tracked client addresses; beyond it only the total limit applies to new ones. */
    private static final int MAX_CLIENTS = 10_000;

    private final Clock clock;
    private final Map<String, Deque<Long>> failuresByClient = new HashMap<>();
    private final Deque<Long> allFailures = new ArrayDeque<>();
    /** Attempts of a client that were admitted by {@link #tryAcquire} and are not settled yet. */
    private final Map<String, Integer> inFlight = new HashMap<>();

    public LoginRateLimiter(Clock clock) {
        this.clock = clock;
    }

    /**
     * @return empty if the client may try now, otherwise the number of seconds to wait (at least 1)
     */
    public synchronized OptionalLong retryAfterSeconds(String client) {
        long now = clock.millis();
        expire(now);
        long waitMs = 0;
        Deque<Long> own = failuresByClient.get(client);
        if (own != null && own.size() >= MAX_FAILURES_PER_CLIENT) {
            waitMs = own.peekFirst() + WINDOW.toMillis() - now;
        }
        return waitMs <= 0 ? OptionalLong.empty() : OptionalLong.of((waitMs + 999) / 1000);
    }

    /**
     * Reserves one attempt for the client, atomically with the limit check.
     *
     * @return empty if the attempt is reserved (settle it with {@link #failed}, {@link #succeeded} or
     *         {@link #release}), otherwise the number of seconds to wait (at least 1)
     */
    public synchronized OptionalLong tryAcquire(String client) {
        OptionalLong blocked = retryAfterSeconds(client);
        if (blocked.isPresent()) {
            return blocked;
        }
        Deque<Long> own = failuresByClient.get(client);
        int used = (own == null ? 0 : own.size()) + inFlight.getOrDefault(client, 0);
        if (used >= MAX_FAILURES_PER_CLIENT) {
            // the budget is taken by attempts still being checked: their outcome decides, retry shortly
            return OptionalLong.of(1);
        }
        inFlight.merge(client, 1, Integer::sum);
        return OptionalLong.empty();
    }

    /** Settles a reserved attempt as a failure. */
    public synchronized void failed(String client) {
        release(client);
        recordFailure(client);
    }

    /** Settles a reserved attempt as a success (forgets the client's failures). */
    public synchronized void succeeded(String client) {
        release(client);
        recordSuccess(client);
    }

    /** Gives a reserved attempt back without counting it (the password was not checked). */
    public synchronized void release(String client) {
        inFlight.computeIfPresent(client, (key, count) -> count <= 1 ? null : count - 1);
    }

    /** How long to delay a login attempt: {@link #GLOBAL_SLOWDOWN} under a broad attack, otherwise zero. */
    public synchronized Duration slowdown() {
        expire(clock.millis());
        return allFailures.size() >= MAX_FAILURES_TOTAL ? GLOBAL_SLOWDOWN : Duration.ZERO;
    }

    public synchronized void recordFailure(String client) {
        long now = clock.millis();
        expire(now);
        allFailures.addLast(now);
        if (failuresByClient.size() < MAX_CLIENTS || failuresByClient.containsKey(client)) {
            failuresByClient.computeIfAbsent(client, key -> new ArrayDeque<>()).addLast(now);
        }
    }

    public synchronized void recordSuccess(String client) {
        failuresByClient.remove(client);
    }

    private void expire(long now) {
        long limit = now - WINDOW.toMillis();
        while (!allFailures.isEmpty() && allFailures.peekFirst() <= limit) {
            allFailures.removeFirst();
        }
        Iterator<Deque<Long>> clients = failuresByClient.values().iterator();
        while (clients.hasNext()) {
            Deque<Long> failures = clients.next();
            while (!failures.isEmpty() && failures.peekFirst() <= limit) {
                failures.removeFirst();
            }
            if (failures.isEmpty()) {
                clients.remove();
            }
        }
    }
}
