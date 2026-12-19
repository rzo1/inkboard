package dev.inkboard.todo.testsupport;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonDirectory;
import dev.inkboard.spi.person.PersonMarker;
import jakarta.annotation.Resource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

/**
 * Stand-ins for what the core provides in production (JDBC helper, clock, person directory) for the
 * module's ApplicationComposer tests. The schema: a minimal {@code core_person} table (the target of
 * the foreign key) and the module's real Flyway migrations.
 */
public final class ComponentDoubles {

    private ComponentDoubles() {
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
                    + "name VARCHAR(100) NOT NULL, sort_order INTEGER DEFAULT 0 NOT NULL)");
            Flyway.configure().dataSource(unmanaged).locations("classpath:db/migration/todo")
                    .table("flyway_schema_history_todo").baselineOnMigrate(true).baselineVersion("0").load()
                    .migrate();
            migrated = true;
        }

        @Produces
        @Dependent
        public Jdbc jdbc() {
            migrate();
            return new Jdbc(managed);
        }
    }

    /** A settable clock. */
    @ApplicationScoped
    public static class TestClock extends Clock {

        private volatile Instant now = Instant.parse("2026-12-09T16:30:00Z");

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

    /** The persons of the stub table {@code core_person}, all with a solid marker. */
    @ApplicationScoped
    public static class Persons implements PersonDirectory {

        @Inject
        private Jdbc jdbc;

        @Override
        public List<Person> persons() {
            return jdbc.query("SELECT id, name, sort_order FROM core_person ORDER BY sort_order, name",
                    rows -> new Person(rows.getLong(1), rows.getString(2),
                            rows.getString(2).substring(0, Math.min(2, rows.getString(2).length())).toUpperCase(),
                            new PersonMarker((int) (rows.getLong(1) * 6 % 16), PersonMarker.Style.SOLID),
                            rows.getInt(3), true));
        }

        @Override
        public Optional<Person> find(long id) {
            return persons().stream().filter(person -> person.id() == id).findFirst();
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
