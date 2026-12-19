package dev.inkboard.messages.component;

import static dev.inkboard.messages.component.MessagesComponentTest.body;
import static dev.inkboard.messages.component.MessagesComponentTest.json;
import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.person.PersonData;
import dev.inkboard.core.person.PersonService;
import dev.inkboard.messages.web.MessagesResource;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonMarker;
import jakarta.inject.Inject;
import jakarta.transaction.TransactionManager;
import jakarta.ws.rs.core.Response;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.openejb.OpenEJB;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Races between assigning a message to a person and deleting that person (M6c, like the TODO module's
 * {@code TodoRaceAdversaryComponentTest}). Only the plain foreign keys of {@code messages_addressee} protect
 * the invariant "no addressee row references a missing person": PostgreSQL's FK check takes
 * {@code FOR KEY SHARE} on the person row, so
 * <ul>
 *   <li>a deletion waits for an uncommitted assignment and its {@code ON DELETE CASCADE} then removes it;</li>
 *   <li>an assignment waits for an uncommitted deletion and fails with 23503, answered with
 *       400 {@code unknown_person}.</li>
 * </ul>
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class MessagesAddresseeRaceComponentTest extends MessagesComponentTestBase {

    private static final String HELLO = "\"content\":{\"paragraphs\":[{\"runs\":[{\"text\":\"Hallo\"}]}]}";

    private final ExecutorService pool = Executors.newFixedThreadPool(2);

    @Inject
    private MessagesResource resource;

    @Inject
    private PersonService persons;

    @Inject
    private Jdbc jdbc;

    private Person ben;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM messages_message");
        for (Person person : persons.persons()) {
            persons.delete(person.id(), PersonDeletionPolicy.MOVE_TO_SHARED);
        }
        ben = persons.create(new PersonData("Ben", "BE", new PersonMarker(6, PersonMarker.Style.SOLID), null, true));
    }

    @AfterAll
    void shutdown() {
        pool.shutdownNow();
    }

    private long orphans() {
        return jdbc.queryOne("SELECT COUNT(*) FROM messages_addressee a WHERE NOT EXISTS "
                + "(SELECT 1 FROM core_person p WHERE p.id = a.person_id)", row -> row.getLong(1)).orElseThrow();
    }

    private Response createForBen() {
        return resource.create(body("{\"title\":\"Für Ben\",\"addressees\":[\"" + ben.id() + "\"]," + HELLO + "}"),
                null);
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

    @Test
    void aDeletionWaitsForAnUncommittedAssignmentAndCascades() throws Exception {
        CountDownLatch created = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<Response> create = inTransaction(this::createForBen, created, release);
        assertThat(created.await(20, TimeUnit.SECONDS)).isTrue();

        Future<?> delete = pool.submit(() -> {
            persons.delete(ben.id(), PersonDeletionPolicy.MOVE_TO_SHARED);
            return null;
        });
        // the deletion is blocked by the FK check's lock on Ben's row (well below lock_timeout 5 s)
        try {
            delete.get(1, TimeUnit.SECONDS);
        } catch (TimeoutException expected) {
            // still waiting, as it must
        }
        release.countDown();
        assertThat(create.get(20, TimeUnit.SECONDS).getStatus()).isEqualTo(201);
        delete.get(20, TimeUnit.SECONDS);

        assertThat(orphans()).isZero();
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM messages_message", row -> row.getLong(1))).contains(1L);
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM messages_addressee", row -> row.getLong(1))).contains(0L);
    }

    /** A message whose row is locked by an uncommitted concurrent change (version bumped) while {@code action} runs. */
    private Response racingAConcurrentChange(java.util.function.Function<String, Response> action) throws Exception {
        String id = json(resource.create(body("{\"title\":\"Gruß\"," + HELLO + "}"), null)).getString("id");
        CountDownLatch changed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<Object> change = inTransaction(() -> {
            jdbc.update("UPDATE messages_message SET version = version + 1 WHERE id = ?", id);
            return null;
        }, changed, release);
        assertThat(changed.await(20, TimeUnit.SECONDS)).isTrue();

        Future<Response> racing = pool.submit(() -> action.apply(id));
        Thread.sleep(500);
        release.countDown();
        change.get(20, TimeUnit.SECONDS);
        return racing.get(20, TimeUnit.SECONDS);
    }

    @Test
    void aToggleRacingAConcurrentChangeIsAConflictNotAnInternalError() throws Exception {
        Response response = racingAConcurrentChange(
                id -> resource.patch(id, body("{\"enabled\":false}"), null));

        assertThat(response.getStatus()).as(String.valueOf(response.getEntity())).isEqualTo(409);
        assertThat(json(response).getString("code")).isEqualTo("conflict");
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM messages_message WHERE enabled", row -> row.getLong(1)))
                .contains(1L);
    }

    @Test
    void aDeletionRacingAConcurrentChangeIsAConflictNotAnInternalError() throws Exception {
        Response response = racingAConcurrentChange(resource::delete);

        assertThat(response.getStatus()).as(String.valueOf(response.getEntity())).isEqualTo(409);
        assertThat(json(response).getString("code")).isEqualTo("conflict");
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM messages_message", row -> row.getLong(1))).contains(1L);
    }

    @Test
    void anAssignmentRacingAnUncommittedDeletionFailsWithUnknownPerson() throws Exception {
        CountDownLatch deleted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<Object> delete = inTransaction(() -> {
            persons.delete(ben.id(), PersonDeletionPolicy.MOVE_TO_SHARED);
            return null;
        }, deleted, release);
        assertThat(deleted.await(20, TimeUnit.SECONDS)).isTrue();

        // Ben is still visible to the assignment (the deletion is not committed); its FK check waits
        Future<Response> create = pool.submit(this::createForBen);
        Thread.sleep(300);
        release.countDown();
        delete.get(20, TimeUnit.SECONDS);
        Response response = create.get(20, TimeUnit.SECONDS);

        assertThat(response.getStatus()).as(String.valueOf(response.getEntity())).isEqualTo(400);
        assertThat(json(response).getString("code")).isEqualTo("unknown_person");
        assertThat(orphans()).isZero();
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM messages_message", row -> row.getLong(1))).contains(0L);
    }
}
