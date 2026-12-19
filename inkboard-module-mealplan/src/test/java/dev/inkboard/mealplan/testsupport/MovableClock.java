package dev.inkboard.mealplan.testsupport;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Replaces the core's {@code ClockProducer} in the component tests: the application clock stands
 * still at {@link #START} until a test moves it. The clock's own zone is UTC on purpose, so a test
 * fails if code takes "today" from the clock's zone instead of the target's.
 */
@ApplicationScoped
public class MovableClock {

    /** Wednesday 2026-12-09 17:30 in Berlin (ISO week 2026-W50), the clock of the demo data. */
    public static final Instant START = Instant.parse("2026-12-09T16:30:00Z");

    private static final AtomicReference<Instant> NOW = new AtomicReference<>(START);

    private static final Clock CLOCK = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return NOW.get();
        }
    };

    public static void set(Instant instant) {
        NOW.set(instant);
    }

    public static void reset() {
        NOW.set(START);
    }

    @Produces
    @Dependent
    public Clock produce() {
        return CLOCK;
    }
}
