package dev.inkboard.transit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.testsupport.TestPostgres;
import dev.inkboard.transit.config.CommuteInput;
import dev.inkboard.transit.config.CommuteRecord;
import dev.inkboard.transit.config.CommuteService;
import dev.inkboard.transit.config.ProviderConfig;
import dev.inkboard.transit.config.ProviderInput;
import dev.inkboard.transit.config.ProviderService;
import dev.inkboard.transit.config.TransitPersonHook;
import dev.inkboard.transit.testsupport.TransitDoubles;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.transaction.TransactionManager;
import java.io.StringReader;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.openejb.OpenEJB;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.jee.jpa.unit.JaxbPersistenceFactory;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Races between saving a commute and deleting what it references (M6c port, like the TODO, messages and calendar
 * race tests). Only the plain foreign keys decide, no application lock: PostgreSQL's key check takes
 * {@code FOR KEY SHARE} on the parent row, so in both orders
 * <ul>
 *   <li>a person deletion waits for an uncommitted assignment and its {@code ON DELETE CASCADE} removes it, or the
 *       assignment waits for an uncommitted deletion and fails with 23503: 400 {@code unknown_person};</li>
 *   <li>a provider deletion waits for an uncommitted commute and fails with 23503 ({@code ON DELETE RESTRICT}):
 *       409 {@code in_use}; or the commute waits for an uncommitted provider deletion and fails with 23503:
 *       400 {@code validation_failed} ({@code providerId: no such provider}).</li>
 * </ul>
 * No orphan rows in any order.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class TransitRaceComponentTest {

    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @Module
    @Classes(cdi = true, value = {
            TransitModule.class, ProviderService.class, CommuteService.class, TransitPersonHook.class,
            TransitDoubles.Infrastructure.class, TransitDoubles.TestClock.class, TransitDoubles.FakeCipher.class,
            TransitDoubles.Persons.class, TransitDoubles.Tx.class})
    public WebApp app() {
        return new WebApp().contextRoot("transit-race");
    }

    @Module
    public Persistence persistence() throws Exception {
        return JaxbPersistenceFactory.getPersistence(Persistence.class,
                TransitModule.class.getResource("/META-INF/persistence.xml"));
    }

    @Configuration
    public Properties configuration() {
        return TestPostgres.database(getClass()).openEjbProperties(16);
    }

    @Inject
    private TransitDoubles.Infrastructure infrastructure;
    @Inject
    private Jdbc jdbc;
    @Inject
    private ProviderService providers;
    @Inject
    private CommuteService commutes;
    @Inject
    private TransitPersonHook hook;
    @Inject
    private TransitDoubles.Tx tx;

    private String providerId;

    @BeforeEach
    void clean() {
        infrastructure.migrate();
        jdbc.update("DELETE FROM transit_commute");
        jdbc.update("DELETE FROM transit_provider WHERE id <> 'efa-bw'");
        jdbc.update("DELETE FROM core_person");
        jdbc.update("INSERT INTO core_person (id, name) VALUES (1, 'Anna'), (2, 'Ben')");
        ProviderConfig provider = providers.create(ProviderInput.merge(null,
                json("{\"name\":\"VVS\",\"kind\":\"efa\",\"baseUrl\":\"https://www3.vvs.de/mngvvs\"}")));
        providerId = provider.id();
    }

    @AfterAll
    void shutdown() {
        pool.shutdownNow();
    }

    private static JsonObject json(String text) {
        return Json.createReader(new StringReader(text)).readObject();
    }

    private CommuteRecord createFor(long personId) {
        return commutes.create(CommuteInput.merge(null, json("{\"name\":\"Ben Stuttgart\",\"personIds\":[\""
                + personId + "\"],\"providerId\":\"" + providerId + "\",\"stopId\":\"de:08125:1438\","
                + "\"windows\":[{\"days\":[\"MON\"],\"start\":\"06:30\",\"end\":\"08:00\"}]}")));
    }

    /** The core's person deletion: every module's hook, then the row, in one transaction. */
    private Void deletePerson(long personId) {
        hook.onPersonDeleted(personId, PersonDeletionPolicy.MOVE_TO_SHARED);
        jdbc.update("DELETE FROM core_person WHERE id = ?", personId);
        return null;
    }

    private long count(String sql) {
        return jdbc.queryOne(sql, rs -> rs.getLong(1)).orElseThrow();
    }

    private long personOrphans() {
        return count("SELECT COUNT(*) FROM transit_commute_person a WHERE NOT EXISTS "
                + "(SELECT 1 FROM core_person p WHERE p.id = a.person_id)");
    }

    private long providerOrphans() {
        return count("SELECT COUNT(*) FROM transit_commute c WHERE NOT EXISTS "
                + "(SELECT 1 FROM transit_provider p WHERE p.id = c.provider_id)");
    }

    /** Runs {@code work} in a JTA transaction of its own that commits only after {@code release}. */
    private <T> Future<T> inTransaction(Callable<T> work, CountDownLatch done, CountDownLatch release) {
        return pool.submit(() -> {
            TransactionManager tm = OpenEJB.getTransactionManager();
            tm.begin();
            try {
                T result = work.call();
                done.countDown();
                release.await(20, TimeUnit.SECONDS);
                tm.commit();
                return result;
            } catch (Exception | Error e) {
                done.countDown();
                if (tm.getTransaction() != null) {
                    tm.rollback();
                }
                throw e;
            }
        });
    }

    /** The second party must be blocked by the first one's row lock (well below lock_timeout 5 s). */
    private static void assertWaiting(Future<?> future) throws Exception {
        try {
            future.get(1, TimeUnit.SECONDS);
            throw new AssertionError("expected the second transaction to wait for the first one's lock");
        } catch (TimeoutException expected) {
            // still waiting, as it must
        }
    }

    private static ApiError apiError(Future<?> future) throws Exception {
        try {
            future.get(20, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            for (Throwable cause = e.getCause(); cause != null; cause = cause.getCause()) {
                if (cause instanceof ApiError error) {
                    return error;
                }
            }
            throw e;
        }
        throw new AssertionError("expected an ApiError");
    }

    @Test
    void aPersonDeletionWaitsForAnUncommittedAssignmentAndCascades() throws Exception {
        CountDownLatch created = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<CommuteRecord> create = inTransaction(() -> createFor(2), created, release);
        assertThat(created.await(20, TimeUnit.SECONDS)).isTrue();

        Future<Void> delete = pool.submit(() -> tx.call(() -> deletePerson(2)));
        assertWaiting(delete);
        release.countDown();
        CommuteRecord commute = create.get(20, TimeUnit.SECONDS);
        delete.get(20, TimeUnit.SECONDS);

        assertThat(personOrphans()).isZero();
        assertThat(commutes.commute(commute.id()).shared()).as("Ben's row was removed by the cascade").isTrue();
    }

    @Test
    void anAssignmentRacingAnUncommittedPersonDeletionFailsWithUnknownPerson() throws Exception {
        CountDownLatch deleted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<Void> delete = inTransaction(() -> deletePerson(2), deleted, release);
        assertThat(deleted.await(20, TimeUnit.SECONDS)).isTrue();

        // Ben still passes the service's check (the deletion is not committed); the key check waits
        Future<CommuteRecord> create = pool.submit(() -> createFor(2));
        assertWaiting(create);
        release.countDown();
        delete.get(20, TimeUnit.SECONDS);

        ApiError error = apiError(create);
        assertThat(error.status()).isEqualTo(400);
        assertThat(error.code()).isEqualTo("unknown_person");
        assertThat(error.details()).containsExactly("personIds: no such person");
        assertThat(personOrphans()).isZero();
        assertThat(count("SELECT COUNT(*) FROM transit_commute")).as("rolled back as a whole").isZero();
    }

    @Test
    void aReassignmentRacingAnUncommittedPersonDeletionFailsWithUnknownPerson() throws Exception {
        CommuteRecord anna = createFor(1);
        CountDownLatch deleted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<Void> delete = inTransaction(() -> deletePerson(2), deleted, release);
        assertThat(deleted.await(20, TimeUnit.SECONDS)).isTrue();

        Future<CommuteRecord> update = pool.submit(() -> commutes.update(anna.id(), anna.version(),
                CommuteInput.merge(commutes.commute(anna.id()), json("{\"personIds\":[\"1\",\"2\"]}"))));
        assertWaiting(update);
        release.countDown();
        delete.get(20, TimeUnit.SECONDS);

        assertThat(apiError(update).code()).isEqualTo("unknown_person");
        assertThat(personOrphans()).isZero();
        assertThat(commutes.commute(anna.id()).persons()).as("unchanged: the update was rolled back")
                .extracting(p -> p.id()).containsExactly(1L);
    }

    @Test
    void aProviderDeletionWaitsForAnUncommittedCommuteAndFailsWithInUse() throws Exception {
        CountDownLatch created = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<CommuteRecord> create = inTransaction(() -> createFor(1), created, release);
        assertThat(created.await(20, TimeUnit.SECONDS)).isTrue();

        Future<Void> delete = pool.submit(() -> {
            providers.delete(providerId);
            return null;
        });
        assertWaiting(delete);
        release.countDown();
        create.get(20, TimeUnit.SECONDS);

        ApiError error = apiError(delete);
        assertThat(error.status()).isEqualTo(409);
        assertThat(error.code()).isEqualTo("in_use");
        assertThat(providers.find(providerId)).isPresent();
        assertThat(count("SELECT COUNT(*) FROM transit_commute")).isEqualTo(1);
        assertThat(providerOrphans()).isZero();
    }

    @Test
    void aCommuteRacingAnUncommittedProviderDeletionFailsWithNoSuchProvider() throws Exception {
        CountDownLatch deleted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<Void> delete = inTransaction(() -> {
            providers.delete(providerId);
            return null;
        }, deleted, release);
        assertThat(deleted.await(20, TimeUnit.SECONDS)).isTrue();

        // the provider is still visible to the service's check; the key check of the insert waits
        Future<CommuteRecord> create = pool.submit(() -> createFor(1));
        assertWaiting(create);
        release.countDown();
        delete.get(20, TimeUnit.SECONDS);

        ApiError error = apiError(create);
        assertThat(error.status()).isEqualTo(400);
        assertThat(error.code()).isEqualTo("validation_failed");
        assertThat(error.details()).containsExactly("providerId: no such provider");
        assertThat(providers.find(providerId)).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM transit_commute")).isZero();
        assertThat(providerOrphans()).isZero();
    }

    @Test
    void aProviderInUseCannotBeDeletedAndAnUnusedOneCan() {
        createFor(1);
        try {
            providers.delete(providerId);
            throw new AssertionError("expected 409 in_use");
        } catch (RuntimeException e) {
            assertThat(e).isInstanceOfSatisfying(ApiError.class, error -> assertThat(error.code()).isEqualTo("in_use"));
        }
        assertThat(providers.find(providerId)).isPresent();
        jdbc.update("DELETE FROM transit_commute");
        providers.delete(providerId);
        assertThat(providers.find(providerId)).isEmpty();
    }

    @Test
    void concurrentCreatesOfTheSameKindGetDistinctIdsWithoutAUniqueViolation() throws Exception {
        CountDownLatch created = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // "efa" exists (clean()); the first create claims "efa-2" and holds it uncommitted
        Future<ProviderConfig> first = inTransaction(() -> providers.create(ProviderInput.merge(null,
                json("{\"name\":\"A\",\"kind\":\"efa\"}"))), created, release);
        assertThat(created.await(20, TimeUnit.SECONDS)).isTrue();
        // the second one waits on the uncommitted "efa-2" (ON CONFLICT checks it), then takes "efa-3"
        Future<ProviderConfig> second = pool.submit(() -> providers.create(ProviderInput.merge(null,
                json("{\"name\":\"B\",\"kind\":\"efa\"}"))));
        assertWaiting(second);
        release.countDown();

        assertThat(List.of(first.get(20, TimeUnit.SECONDS).id(), second.get(20, TimeUnit.SECONDS).id()))
                .containsExactlyInAnyOrder("efa-2", "efa-3");
    }
}
