package dev.inkboard.core.testsupport;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Replaces {@code ClockProducer} in component tests: the application's clock stands still at
 * {@link #START} until a test moves it.
 */
@ApplicationScoped
public class TestClock {

    /** Sunday, 6 December 2026, 14:05 in Berlin. */
    public static final Instant START = Instant.parse("2026-12-06T13:05:00Z");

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

    public static void advance(Duration duration) {
        NOW.updateAndGet(now -> now.plus(duration));
    }

    public static void reset() {
        NOW.set(START);
    }

    public static Clock clock() {
        return CLOCK;
    }

    @Produces
    @Dependent
    public Clock produce() {
        return CLOCK;
    }
}
