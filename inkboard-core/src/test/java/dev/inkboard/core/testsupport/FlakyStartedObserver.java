package dev.inkboard.core.testsupport;

import dev.inkboard.spi.InkboardStarted;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.persistence.PersistenceException;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A module's {@link InkboardStarted} observer that, when {@link #ARMED} before the deployment, fails its first
 * call like a session ended by a PostgreSQL restart (57P01) and succeeds afterwards. Unarmed (all other tests) it
 * only counts.
 */
@ApplicationScoped
public class FlakyStartedObserver {

    public static final AtomicBoolean ARMED = new AtomicBoolean();
    public static final AtomicInteger CALLS = new AtomicInteger();
    public static final AtomicInteger SUCCEEDED = new AtomicInteger();

    void onStarted(@Observes InkboardStarted event) {
        CALLS.incrementAndGet();
        if (ARMED.compareAndSet(true, false)) {
            throw new PersistenceException("seeding failed", new SQLException(
                    "FATAL: terminating connection due to administrator command", "57P01"));
        }
        SUCCEEDED.incrementAndGet();
    }
}
