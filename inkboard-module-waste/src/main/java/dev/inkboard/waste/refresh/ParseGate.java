package dev.inkboard.waste.refresh;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * One expansion of a waste calendar at a time in the whole application, so a few large feeds cannot occupy several
 * cores at once. Waits are bounded; a busy gate is not a failure of the source.
 */
@ApplicationScoped
public class ParseGate {

    /** How long a refresh waits for the gate. */
    public static final Duration REFRESH_WAIT = Duration.ofSeconds(20);

    /** The gate was busy for the whole wait. */
    public static final class BusyException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        BusyException() {
            super("Waste calendar expansion busy", null, false, false);
        }
    }

    private final Semaphore permits = new Semaphore(1, true);

    public <T> T run(Duration wait, Supplier<T> work) {
        boolean acquired;
        try {
            acquired = permits.tryAcquire(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusyException();
        }
        if (!acquired) {
            throw new BusyException();
        }
        try {
            return work.get();
        } finally {
            permits.release();
        }
    }
}
