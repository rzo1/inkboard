package dev.inkboard.messages.component;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

/** Replaces the core's {@code ClockProducer} in the component tests: a clock the test moves. */
@ApplicationScoped
public class TestClock {

    /** Monday, 7 December 2026, 07:30 in Berlin. */
    public static final Instant START = Instant.parse("2026-12-07T06:30:00Z");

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
