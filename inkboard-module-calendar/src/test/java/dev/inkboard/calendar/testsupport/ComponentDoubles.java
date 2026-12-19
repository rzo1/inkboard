package dev.inkboard.calendar.testsupport;

import dev.inkboard.calendar.http.CalendarHttp;
import dev.inkboard.calendar.http.CalendarHttpRequest;
import dev.inkboard.calendar.http.CalendarHttpResponse;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonDirectory;
import dev.inkboard.spi.person.PersonMarker;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.spi.settings.SettingsStore;
import dev.inkboard.spi.status.DataSourceStatus;
import jakarta.annotation.Resource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.transaction.Transactional;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

/**
 * Stand-ins for what the core provides in production (JDBC helper, clock, secret cipher, settings,
 * status registry, persons) plus a scripted calendar HTTP stack, for the module's ApplicationComposer
 * tests. The schema: a minimal {@code core_person} table (the foreign key target) and the module's
 * real Flyway migrations.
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
                    + "name VARCHAR(100) NOT NULL)");
            Flyway.configure().dataSource(unmanaged).locations("classpath:db/migration/calendar")
                    .table("flyway_schema_history_calendar").baselineOnMigrate(true).baselineVersion("0").load()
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

        private volatile Instant now = Instant.parse("2026-12-01T09:00:00Z");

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

    @ApplicationScoped
    public static class MemorySettings implements SettingsStore {

        private final Map<String, String> values = new ConcurrentHashMap<>();

        @Override
        public Optional<String> get(String key) {
            return Optional.ofNullable(values.get(key));
        }

        @Override
        public void put(String key, String value) {
            values.put(key, value);
        }

        @Override
        public void remove(String key) {
            values.remove(key);
        }

        @Override
        public Map<String, String> withPrefix(String prefix) {
            Map<String, String> result = new TreeMap<>();
            values.forEach((key, value) -> {
                if (key.startsWith(prefix)) {
                    result.put(key, value);
                }
            });
            return result;
        }

        @Override
        public void putSecret(String key, String plaintext) {
            values.put(key, plaintext);
        }

        @Override
        public Optional<String> getSecret(String key) {
            return get(key);
        }
    }

    /** Records the status calls: source id to the last "ok"/"failed: message". */
    @ApplicationScoped
    public static class RecordingStatus implements DataSourceStatus {

        private final Map<String, String> last = Collections.synchronizedMap(new LinkedHashMap<>());

        private final Map<String, Instant> next = Collections.synchronizedMap(new LinkedHashMap<>());

        public Map<String, String> last() {
            return last;
        }

        /** The reported next attempts (like the core registry: only for sources that have an entry). */
        public Map<String, Instant> next() {
            return next;
        }

        @Override
        public void recordNextAttempt(String sourceId, Instant at) {
            if (last.containsKey(sourceId)) {
                next.put(sourceId, at);
            }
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
            next.remove(sourceId);
        }
    }

    /** Persons 1 (Anna) and 2 (Ben), also as rows of the stub table. */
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

    /** Answers calendar requests from a queue of scripted responses. */
    @ApplicationScoped
    public static class ScriptedHttp implements CalendarHttp {

        private final Deque<Function<CalendarHttpRequest, CalendarHttpResponse>> answers = new ArrayDeque<>();
        private final List<CalendarHttpRequest> requests = Collections.synchronizedList(new ArrayList<>());

        public List<CalendarHttpRequest> requests() {
            return requests;
        }

        public synchronized ScriptedHttp reset() {
            answers.clear();
            requests.clear();
            return this;
        }

        public synchronized ScriptedHttp then(Function<CalendarHttpRequest, CalendarHttpResponse> answer) {
            answers.add(answer);
            return this;
        }

        public ScriptedHttp then(int status, Map<String, List<String>> headers, String body) {
            return then(request -> new CalendarHttpResponse(status, request.uri(), headers, body));
        }

        @Override
        public CalendarHttpResponse execute(CalendarHttpRequest request) {
            Function<CalendarHttpRequest, CalendarHttpResponse> answer;
            synchronized (this) {
                requests.add(request);
                answer = answers.poll();
            }
            if (answer == null) {
                throw new AssertionError("Unexpected request " + request);
            }
            return answer.apply(request);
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
