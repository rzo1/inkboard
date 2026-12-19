package dev.inkboard.transit.testsupport;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonDirectory;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.schedule.PlacedWidget;
import dev.inkboard.spi.schedule.TargetLayouts;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.spi.status.DataSourceStatus;
import jakarta.annotation.Resource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.json.JsonValue;
import jakarta.transaction.Transactional;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

/**
 * Stand-ins for what the core provides in production (JDBC helper, clock, secret cipher, status registry, persons,
 * the shared SSRF guard) for the module's ApplicationComposer tests. Schema: a minimal {@code core_person} table
 * (foreign key target) plus the module's real Flyway migrations.
 */
public final class TransitDoubles {

    private TransitDoubles() {
    }

    /** JDBC helper on the container's JTA DataSource, after migrating the schema once. */
    @ApplicationScoped
    public static class Infrastructure {

        @Resource(name = "jdbc/inkboard")
        private DataSource managed;

        @Resource(name = "jdbc/inkboardNonJta")
        private DataSource unmanaged;

        private volatile boolean migrated;

        public synchronized void migrate() {
            if (migrated) {
                return;
            }
            new Jdbc(unmanaged).execute("CREATE TABLE IF NOT EXISTS core_person (id BIGINT PRIMARY KEY, "
                    + "name VARCHAR(100) NOT NULL)");
            Flyway.configure().dataSource(unmanaged).locations("classpath:db/migration/transit")
                    .table("flyway_schema_history_transit").baselineOnMigrate(true).baselineVersion("0").load()
                    .migrate();
            migrated = true;
        }

        @Produces
        @Dependent
        public Jdbc jdbc() {
            migrate();
            return new Jdbc(managed);
        }

        /** The core's guard with loopback allowed (the EFA stub listens on 127.0.0.1). */
        @Produces
        @Dependent
        public UrlGuard urlGuard() {
            return new UrlGuard(UrlGuardPolicy.DEFAULT.withLoopback(true), HostResolver.system());
        }
    }

    /** A settable clock. */
    @ApplicationScoped
    public static class TestClock extends Clock {

        private volatile Instant now = Instant.parse("2026-12-07T05:25:00Z");

        public void set(Instant instant) {
            now = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** Reversible, recognizable "encryption" ({@code enc:} + Base64). */
    @ApplicationScoped
    public static class FakeCipher implements SecretCipher {

        @Override
        public String encrypt(String plaintext) {
            return "enc:" + Base64.getEncoder().encodeToString(plaintext.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public String decrypt(String encrypted) {
            return new String(Base64.getDecoder().decode(encrypted.substring(4)), StandardCharsets.UTF_8);
        }
    }

    /** Records the status calls: source id to the last "ok"/"failed: message". */
    @ApplicationScoped
    public static class RecordingStatus implements DataSourceStatus {

        private final Map<String, String> last = Collections.synchronizedMap(new LinkedHashMap<>());

        public Map<String, String> last() {
            return last;
        }

        @Override
        public void recordSuccess(String sourceId, LocalizedText label, Instant at) {
            last.put(sourceId, "ok");
        }

        @Override
        public void recordFailure(String sourceId, LocalizedText label, Instant at, String message) {
            last.put(sourceId, "failed: " + message);
        }

        @Override
        public void remove(String sourceId) {
            last.remove(sourceId);
        }
    }

    /** Persons 1 (Anna) and 2 (Ben), also rows of the stub table. */
    @ApplicationScoped
    public static class Persons implements PersonDirectory {

        public static final Person ANNA = new Person(1, "Anna", "AN", new PersonMarker(3, PersonMarker.Style.SOLID),
                0, true);
        public static final Person BEN = new Person(2, "Ben", "BE", new PersonMarker(9, PersonMarker.Style.SOLID),
                1, true);

        @Override
        public List<Person> persons() {
            return List.of(ANNA, BEN);
        }

        @Override
        public Optional<Person> find(long id) {
            return persons().stream().filter(person -> person.id() == id).findFirst();
        }
    }

    /**
     * The core's target layouts: by default one Berlin target with a departures widget showing all commutes;
     * settable per test.
     */
    @ApplicationScoped
    public static class Layouts implements TargetLayouts {

        public static final TargetLayouts.TargetWidgets BERLIN_ALL = new TargetLayouts.TargetWidgets("t1",
                ZoneId.of("Europe/Berlin"), List.of(new PlacedWidget("transit.departures",
                JsonValue.EMPTY_JSON_OBJECT)));

        private volatile List<TargetLayouts.TargetWidgets> targets = List.of(BERLIN_ALL);
        private final AtomicInteger reads = new AtomicInteger();

        public void set(List<TargetLayouts.TargetWidgets> value) {
            targets = List.copyOf(value);
        }

        public int reads() {
            return reads.get();
        }

        @Override
        public List<TargetLayouts.TargetWidgets> targets() {
            reads.incrementAndGet();
            return targets;
        }
    }

    /** Runs code in a container transaction (like the core's person deletion). */
    @ApplicationScoped
    public static class Tx {

        @Transactional
        public <T> T call(Supplier<T> work) {
            return work.get();
        }
    }
}
