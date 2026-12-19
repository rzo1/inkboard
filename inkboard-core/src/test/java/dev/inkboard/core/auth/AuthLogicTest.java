package dev.inkboard.core.auth;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.testsupport.TestClock;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Password hashing and policy, login rate limit, sessions: plain logic with a controllable clock. */
class AuthLogicTest {

    @AfterEach
    void resetClock() {
        TestClock.reset();
    }

    @Test
    void pbkdf2HashesAreSaltedAndVerifiable() {
        PasswordHasher hasher = new PasswordHasher(1_000);

        String first = hasher.hash("Grüne Äpfel 42");
        String second = hasher.hash("Grüne Äpfel 42");

        assertThat(first).startsWith("pbkdf2-sha256$1000$").isNotEqualTo(second).doesNotContain("Äpfel");
        assertThat(hasher.verify("Grüne Äpfel 42", first)).isTrue();
        assertThat(hasher.verify("Grüne Äpfel 43", first)).isFalse();
        assertThat(hasher.verify("x", "garbage")).isFalse();
        assertThat(hasher.verify("x", null)).isFalse();
        assertThat(hasher.needsRehash(first)).isFalse();
        assertThat(new PasswordHasher().needsRehash(first)).isTrue();
        assertThat(PasswordHasher.DEFAULT_ITERATIONS).isGreaterThanOrEqualTo(600_000);
    }

    @Test
    void constantTimeEqualsHandlesNullAndLength() {
        assertThat(PasswordHasher.constantTimeEquals("abc", "abc")).isTrue();
        assertThat(PasswordHasher.constantTimeEquals("abc", "abd")).isFalse();
        assertThat(PasswordHasher.constantTimeEquals("abc", "abcd")).isFalse();
        assertThat(PasswordHasher.constantTimeEquals(null, "abc")).isFalse();
        assertThat(PasswordHasher.constantTimeEquals("abc", null)).isFalse();
    }

    @Test
    void passwordPolicy() {
        assertThat(PasswordPolicy.problem("kurz", "old")).contains("password_too_short");
        assertThat(PasswordPolicy.problem("        ", "old")).contains("password_too_short");
        assertThat(PasswordPolicy.problem("x".repeat(201), "old")).contains("password_too_long");
        assertThat(PasswordPolicy.problem("same-password", "same-password")).contains("password_unchanged");
        assertThat(PasswordPolicy.problem("äöüßäöüß", "old")).isEmpty();
        assertThat(PasswordPolicy.problem(null, "old")).contains("password_too_short");
    }

    @Test
    void fiveFailuresPerClientBlockForFiveMinutes() {
        LoginRateLimiter limiter = new LoginRateLimiter(TestClock.clock());
        for (int i = 0; i < 4; i++) {
            limiter.recordFailure("10.0.0.1");
            TestClock.advance(Duration.ofSeconds(10));
        }
        assertThat(limiter.retryAfterSeconds("10.0.0.1")).isEmpty();
        limiter.recordFailure("10.0.0.1");

        assertThat(limiter.retryAfterSeconds("10.0.0.1").getAsLong()).isEqualTo(260);
        assertThat(limiter.retryAfterSeconds("10.0.0.2")).as("other clients are not affected").isEmpty();
        TestClock.advance(Duration.ofSeconds(261));
        assertThat(limiter.retryAfterSeconds("10.0.0.1")).isEmpty();
    }

    @Test
    void aSuccessfulLoginForgetsTheClientsFailures() {
        LoginRateLimiter limiter = new LoginRateLimiter(TestClock.clock());
        for (int i = 0; i < 4; i++) {
            limiter.recordFailure("10.0.0.1");
        }
        limiter.recordSuccess("10.0.0.1");
        limiter.recordFailure("10.0.0.1");

        assertThat(limiter.retryAfterSeconds("10.0.0.1")).isEmpty();
    }

    @Test
    void attemptsStillBeingCheckedCountAgainstTheClientsBudget() {
        LoginRateLimiter limiter = new LoginRateLimiter(TestClock.clock());
        for (int i = 0; i < LoginRateLimiter.MAX_FAILURES_PER_CLIENT; i++) {
            assertThat(limiter.tryAcquire("10.0.0.1")).as("reservation %d", i).isEmpty();
        }
        assertThat(limiter.tryAcquire("10.0.0.1")).as("five attempts in flight").hasValue(1);
        assertThat(limiter.tryAcquire("10.0.0.2")).as("other clients are not affected").isEmpty();

        limiter.release("10.0.0.1");
        assertThat(limiter.tryAcquire("10.0.0.1")).as("a released attempt frees its slot").isEmpty();
        for (int i = 0; i < LoginRateLimiter.MAX_FAILURES_PER_CLIENT; i++) {
            limiter.failed("10.0.0.1");
        }
        assertThat(limiter.tryAcquire("10.0.0.1").getAsLong()).isEqualTo(300);
    }

    @Test
    void parallelAttemptsFromOneClientGetAtMostTheBudget() throws Exception {
        LoginRateLimiter limiter = new LoginRateLimiter(TestClock.clock());
        int threads = 40;
        var start = new java.util.concurrent.CountDownLatch(1);
        var admitted = new java.util.concurrent.atomic.AtomicInteger();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    start.await();
                    if (limiter.tryAcquire("10.0.0.1").isEmpty()) {
                        admitted.incrementAndGet();
                        Thread.sleep(50); // the password check
                        limiter.failed("10.0.0.1");
                    }
                    return null;
                });
            }
            start.countDown();
        }
        assertThat(admitted.get()).isEqualTo(LoginRateLimiter.MAX_FAILURES_PER_CLIENT);
        assertThat(limiter.retryAfterSeconds("10.0.0.1")).isPresent();
    }

    @Test
    void manyFailuresFromEverywhereOnlySlowDownButNeverLockOutAnotherClient() {
        LoginRateLimiter limiter = new LoginRateLimiter(TestClock.clock());
        assertThat(limiter.slowdown()).isZero();
        for (int i = 0; i < LoginRateLimiter.MAX_FAILURES_TOTAL; i++) {
            limiter.recordFailure("10.1." + (i / 250) + "." + (i % 250));
        }

        assertThat(limiter.retryAfterSeconds("192.168.1.9")).as("the admin's own device").isEmpty();
        assertThat(limiter.slowdown()).isEqualTo(LoginRateLimiter.GLOBAL_SLOWDOWN);
        TestClock.advance(LoginRateLimiter.WINDOW);
        assertThat(limiter.slowdown()).isZero();
    }

    @Test
    void sessionsHaveRandomTokensAndExpire() {
        SessionRegistry registry = new SessionRegistry(TestClock.clock());
        Set<String> tokens = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            SessionRegistry.Session session = registry.create();
            assertThat(session.token()).hasSizeGreaterThanOrEqualTo(40).isNotEqualTo(session.csrfToken());
            tokens.add(session.token());
        }
        assertThat(tokens).hasSize(20);

        SessionRegistry.Session session = registry.create();
        assertThat(registry.find(session.token())).get().extracting(SessionRegistry.Session::csrfToken)
                .isEqualTo(session.csrfToken());
        // the registry does not keep the token itself, only a key derived from it
        assertThat(registry.find(session.token()).orElseThrow().token()).isNull();
        assertThat(registry.find("forged")).isEmpty();
        assertThat(registry.find(null)).isEmpty();

        TestClock.advance(SessionRegistry.IDLE_TIMEOUT.minusSeconds(1));
        assertThat(registry.find(session.token())).isPresent();
        TestClock.advance(SessionRegistry.IDLE_TIMEOUT.minusSeconds(1));
        assertThat(registry.find(session.token())).as("used recently").isPresent();
        TestClock.advance(SessionRegistry.IDLE_TIMEOUT);
        assertThat(registry.find(session.token())).as("idle too long").isEmpty();
    }

    @Test
    void sessionsEndAfterTheirMaximumAgeEvenWhenUsedAndCanBeInvalidated() {
        SessionRegistry registry = new SessionRegistry(TestClock.clock());
        SessionRegistry.Session session = registry.create();
        SessionRegistry.Session other = registry.create();
        for (int day = 0; day < 89; day++) {
            TestClock.advance(Duration.ofDays(1));
            assertThat(registry.find(session.token())).isPresent();
        }
        TestClock.advance(Duration.ofDays(1));
        assertThat(registry.find(session.token())).isEmpty();

        SessionRegistry.Session keep = registry.create();
        SessionRegistry.Session drop = registry.create();
        registry.invalidateAllExcept(registry.find(keep.token()).orElseThrow());
        assertThat(registry.find(keep.token())).isPresent();
        assertThat(registry.find(drop.token())).isEmpty();
        assertThat(registry.find(other.token())).isEmpty();
        registry.invalidate(registry.find(keep.token()).orElseThrow());
        assertThat(registry.size()).isZero();
    }
}
