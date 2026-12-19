package dev.inkboard.core.auth;

import dev.inkboard.core.auth.SessionRegistry.Session;
import dev.inkboard.core.web.ApiException;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Login, sessions and password change of the single admin user.
 *
 * <p>Passwords and tokens are never logged; failed logins are logged with the client address only.
 */
@ApplicationScoped
public class AuthService {

    private static final Logger LOG = LogManager.getLogger(AuthService.class);

    @Inject
    private AdminAccountService accounts;

    @Inject
    private Clock clock;

    /** Password checks that may hash at the same time (see {@link #throttledMatches}). */
    static final int CONCURRENT_CHECKS = 2;
    /** Longest wait for a free password check before answering 429. */
    static final Duration CHECK_QUEUE_WAIT = Duration.ofSeconds(5);

    private final PasswordHasher hasher = new PasswordHasher();
    private final Semaphore checks = new Semaphore(CONCURRENT_CHECKS, true);
    private SessionRegistry sessions;
    private LoginRateLimiter limiter;

    @PostConstruct
    void init() {
        sessions = new SessionRegistry(clock);
        limiter = new LoginRateLimiter(clock);
    }

    public PasswordHasher hasher() {
        return hasher;
    }

    /**
     * @param client address of the caller, for rate limiting
     * @return the new session (its {@code token} goes into the cookie)
     * @throws ApiException 401 {@code invalid_credentials}, 429 {@code rate_limited}
     */
    public Session login(String password, String client) {
        if (!checkReserved(password, client)) {
            LOG.warn("Failed admin login from {}", client);
            throw new ApiException(401, "invalid_credentials", "Wrong password");
        }
        Session session = sessions.create();
        LOG.info("Admin logged in from {}", client);
        return session;
    }

    /** The live session of a cookie value. */
    public Optional<Session> session(String token) {
        return sessions.find(token);
    }

    public void logout(Session session) {
        sessions.invalidate(session);
    }

    /** True until the bootstrap password was replaced; every admin API refuses until then. */
    public boolean mustChangePassword() {
        return accounts.find().map(AdminAccountService.Account::mustChangePassword).orElse(true);
    }

    /**
     * Replaces the password; all other sessions end.
     *
     * @throws ApiException 400 {@code validation_failed} with {@code currentPassword: invalid_credentials}
     *                      or {@code newPassword: <PasswordPolicy code>}, 429 {@code rate_limited}
     */
    public void changePassword(Session session, String currentPassword, String newPassword, String client) {
        if (!checkReserved(currentPassword, client)) {
            LOG.warn("Password change with a wrong current password from {}", client);
            throw new ApiException(400, "validation_failed", "The current password is wrong",
                    List.of("currentPassword: invalid_credentials"));
        }
        Optional<String> problem = PasswordPolicy.problem(newPassword, currentPassword);
        if (problem.isPresent()) {
            throw new ApiException(400, "validation_failed", switch (problem.get()) {
                case "password_too_short" -> "The new password needs at least " + PasswordPolicy.MIN_LENGTH + " characters";
                case "password_too_long" -> "The new password may have at most " + PasswordPolicy.MAX_LENGTH + " characters";
                default -> "The new password must differ from the current one";
            }, List.of("newPassword: " + problem.get()));
        }
        accounts.store(hasher.hash(newPassword), false, clock.millis());
        sessions.invalidateAllExcept(session);
        LOG.info("Admin password changed");
    }

    /**
     * Checks a password under the rate limit: the attempt is reserved in the limiter <em>before</em> hashing
     * (so parallel requests cannot all pass the limit check) and settled with the result.
     *
     * @return whether the password matches; a mismatch is already recorded as a failure
     * @throws ApiException 429 {@code rate_limited} when the client's budget is used up or the password
     *                      checks are saturated
     */
    private boolean checkReserved(String password, String client) {
        OptionalLong wait = limiter.tryAcquire(client);
        if (wait.isPresent()) {
            throw rateLimited(wait.getAsLong());
        }
        boolean matches;
        try {
            matches = throttledMatches(password);
        } catch (RuntimeException | Error e) {
            limiter.release(client);
            throw e;
        }
        if (matches) {
            limiter.succeeded(client);
        } else {
            limiter.failed(client);
        }
        return matches;
    }

    /**
     * At most {@value #CONCURRENT_CHECKS} PBKDF2 checks run at a time, so a burst of logins (from many
     * addresses) cannot occupy every worker thread with hashing and starve the Kindle endpoint; a caller
     * waits at most {@link #CHECK_QUEUE_WAIT} for its turn and then gets 429. The global slowdown under a
     * broad attack is spent inside the permit, so it throttles the checks instead of parking more threads.
     */
    private boolean throttledMatches(String password) {
        boolean acquired;
        try {
            acquired = checks.tryAcquire(CHECK_QUEUE_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw rateLimited(1);
        }
        if (!acquired) {
            throw rateLimited(1);
        }
        try {
            Duration delay = limiter.slowdown();
            if (!delay.isZero()) {
                Thread.sleep(delay);
            }
            return passwordMatches(password);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw rateLimited(1);
        } finally {
            checks.release();
        }
    }

    private static ApiException rateLimited(long seconds) {
        return new ApiException(429, "rate_limited",
                "Too many failed attempts. Try again in " + seconds + " seconds", List.of(), seconds);
    }

    private boolean passwordMatches(String password) {
        Optional<AdminAccountService.Account> account = accounts.find();
        if (account.isEmpty() || password == null || password.length() > 4 * PasswordPolicy.MAX_LENGTH) {
            return false;
        }
        return hasher.verify(password, account.get().passwordHash());
    }
}
