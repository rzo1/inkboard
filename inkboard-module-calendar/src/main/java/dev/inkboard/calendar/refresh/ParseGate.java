package dev.inkboard.calendar.refresh;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Lets only one feed parse/expansion run at a time in the whole application (a fair semaphore with one
 * permit). Parsing a feed near the limits needs tens of megabytes for a moment (see the adversary
 * round 4 decision); several at once in a 768 MB container would not fit.
 *
 * <p>Every caller waits with a bound: the scheduler, "refresh now" and "test connection" give up with
 * {@link BusyException} when the permit does not come in time. Rendering never comes here: widgets
 * read the stored events.
 */
@ApplicationScoped
public class ParseGate {

    /** How long a scheduled or manual refresh waits for the permit. */
    public static final Duration REFRESH_WAIT = Duration.ofSeconds(60);
    /** How long "test connection" waits (an admin is waiting for the answer). */
    public static final Duration TEST_WAIT = Duration.ofSeconds(20);

    /** The permit did not come in time. */
    public static final class BusyException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        BusyException(String message) {
            super(message);
        }
    }

    private final Semaphore permit = new Semaphore(1, true);

    /**
     * Runs {@code work} while holding the only permit.
     *
     * @throws BusyException if the permit is not available within {@code maxWait}, or the thread is
     *                       interrupted while waiting
     */
    public <T> T run(Duration maxWait, Supplier<T> work) {
        boolean acquired;
        try {
            acquired = permit.tryAcquire(maxWait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusyException("Interrupted while waiting for the calendar parser");
        }
        if (!acquired) {
            throw new BusyException("Another calendar is being parsed; gave up after " + maxWait.toSeconds() + " s");
        }
        try {
            return work.get();
        } finally {
            permit.release();
        }
    }

    /** Permits currently available (0 while a parse runs); for tests and diagnostics. */
    public int available() {
        return permit.availablePermits();
    }
}
