package dev.inkboard.core;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import java.time.Clock;

/**
 * The clock of the application: every "now" (rendering, sessions, rate limiting, last seen) comes
 * from here, so component tests can replace this producer by one with a fixed or movable clock.
 */
@ApplicationScoped
public class ClockProducer {

    @Produces
    @Dependent
    public Clock clock() {
        return Clock.systemUTC();
    }
}
