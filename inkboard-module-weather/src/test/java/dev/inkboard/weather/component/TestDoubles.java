package dev.inkboard.weather.component;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.status.DataSourceStatus;
import dev.inkboard.spi.storage.ModuleFiles;
import dev.inkboard.spi.target.TargetDirectory;
import dev.inkboard.spi.target.TargetInfo;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Stand-ins for what the core provides through the SPI (targets, data directory, status page, clock), so the
 * weather module is tested as a component without depending on the core.
 */
public final class TestDoubles {

    /** Sunday 6 December 2026, 14:05 in Berlin, inside the fixture forecast. */
    public static final Instant START = Instant.parse("2026-12-06T13:05:00Z");

    private static final AtomicReference<Instant> NOW = new AtomicReference<>(START);
    private static final List<TargetInfo> TARGETS = new CopyOnWriteArrayList<>();
    private static final Map<String, Entry> STATUS = new ConcurrentHashMap<>();
    private static volatile Path dataDir;

    private TestDoubles() {
    }

    public static void reset(Path directory) {
        NOW.set(START);
        TARGETS.clear();
        STATUS.clear();
        dataDir = directory;
    }

    public static void advance(Duration duration) {
        NOW.updateAndGet(now -> now.plus(duration));
    }

    public static Instant now() {
        return NOW.get();
    }

    public static TargetInfo target(String id, String name, Double lat, Double lon) {
        return new TargetInfo(id, name, lat, lon, ZoneId.of("Europe/Berlin"), Locale.GERMANY);
    }

    public static void targets(TargetInfo... targets) {
        TARGETS.clear();
        TARGETS.addAll(List.of(targets));
        java.util.function.Consumer<String> rows = targetRows;
        if (rows != null) {
            List.of(targets).forEach(target -> rows.accept(target.id()));
        }
    }

    /**
     * Writes a row of the stand-in {@code core_target} table for a target id (the override table references it with
     * {@code ON DELETE CASCADE}); set by {@link WeatherComponentBase}. Rows are only added, never removed, as the
     * core's targets outlive a test's target list.
     */
    static volatile java.util.function.Consumer<String> targetRows;

    public static Optional<Entry> status(String sourceId) {
        return Optional.ofNullable(STATUS.get(sourceId));
    }

    public static Map<String, Entry> statuses() {
        return Map.copyOf(STATUS);
    }

    public record Entry(LocalizedText label, Instant lastSuccess, Instant lastFailure, String lastError) {
    }

    @ApplicationScoped
    public static class Targets implements TargetDirectory {
        @Override
        public List<TargetInfo> targets() {
            return List.copyOf(TARGETS);
        }

        @Override
        public Optional<TargetInfo> target(String id) {
            return TARGETS.stream().filter(t -> t.id().equals(id)).findFirst();
        }
    }

    @ApplicationScoped
    public static class Status implements DataSourceStatus {
        @Override
        public void recordSuccess(String sourceId, LocalizedText label, Instant at) {
            STATUS.compute(sourceId, (id, old) -> new Entry(label, at, old == null ? null : old.lastFailure(),
                    old == null ? null : old.lastError()));
        }

        @Override
        public void recordFailure(String sourceId, LocalizedText label, Instant at, String message) {
            STATUS.compute(sourceId, (id, old) -> new Entry(label, old == null ? null : old.lastSuccess(), at,
                    message));
        }

        @Override
        public void remove(String sourceId) {
            STATUS.remove(sourceId);
        }
    }

    @ApplicationScoped
    public static class Files_ implements ModuleFiles {
        @Override
        public Path directory(String moduleId) {
            try {
                return Files.createDirectories(dataDir.resolve(moduleId));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** Plays the core's part: fires {@link dev.inkboard.spi.InkboardStarted} once the application is up. */
    @ApplicationScoped
    public static class Starter {
        @jakarta.inject.Inject
        private jakarta.enterprise.event.Event<dev.inkboard.spi.InkboardStarted> started;

        void onStart(@jakarta.enterprise.event.Observes
                @jakarta.enterprise.context.Initialized(ApplicationScoped.class) Object event) {
            started.fire(new dev.inkboard.spi.InkboardStarted(NOW.get()));
        }
    }

    @ApplicationScoped
    public static class ClockProducer {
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

        public static Clock clock() {
            return CLOCK;
        }

        @Produces
        @Dependent
        public Clock produce() {
            return CLOCK;
        }

        /** The core's SSRF guard with loopback allowed (the DWD stub listens on 127.0.0.1). */
        @Produces
        @Dependent
        public dev.inkboard.spi.net.UrlGuard urlGuard() {
            return new dev.inkboard.spi.net.UrlGuard(dev.inkboard.spi.net.UrlGuardPolicy.DEFAULT.withLoopback(true),
                    dev.inkboard.spi.net.HostResolver.system());
        }
    }
}
