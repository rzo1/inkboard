package dev.inkboard.spi;

import java.time.Instant;

/**
 * CDI event fired once by the core when the application has started: the database migrations of
 * all modules have run and the core's startup tasks are done. Modules observe it to start their
 * background work (refresh schedulers), which must not run before their tables exist:
 *
 * <pre>void start(@Observes InkboardStarted event) { ... }</pre>
 *
 * A failing observer aborts the start like any other startup failure (the JVM exits), so observers should
 * only schedule work and never wait for the network.
 *
 * <p><b>Observers must be idempotent.</b> If an observer fails because the database is not available right
 * now (e.g. 57P01 while PostgreSQL restarts), the core retries the start and fires this event again to all
 * observers, also to those that already succeeded. Seeding must check what exists, a scheduler must not start
 * a second time.
 *
 * @param at when the startup finished
 */
public record InkboardStarted(Instant at) {
}
