package dev.inkboard.todo.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import dev.inkboard.testsupport.TestPostgres;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.todo.TodoModule;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.persistence.JpaTodoRepository;
import dev.inkboard.todo.service.TodoFacade;
import dev.inkboard.todo.service.TodoPersonHook;
import dev.inkboard.todo.testsupport.ComponentDoubles;
import dev.inkboard.todo.web.TodoApi;
import dev.inkboard.todo.widget.TodoListWidget;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.openejb.jee.WebApp;
import org.apache.openejb.jee.jpa.unit.JaxbPersistenceFactory;
import org.apache.openejb.jee.jpa.unit.Persistence;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.apache.openejb.testing.Classes;
import org.apache.openejb.testing.Configuration;
import org.apache.openejb.testing.Module;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Races between creating/reassigning a to-do and deleting its owner person.
 *
 * <p>The design claims the foreign key {@code person_id ... ON DELETE SET NULL} is the safety net for a
 * concurrent assignment during a person's deletion (TodoService#onPersonDeleted). An item
 * that points at a person that no longer exists is in no list of {@code GET /api/admin/todos/lists}
 * (persons + shared only): it is invisible in the PWA.
 *
 * <p>On H2 (until M6c) both commits could succeed (its FK check did not lock the parent row), so these tests
 * were disabled. On PostgreSQL (M6c) they run with the plain foreign key and no application lock: the FK
 * check takes {@code FOR KEY SHARE} on the person row, so the deletion waits for an uncommitted assignment
 * (its {@code ON DELETE SET NULL} cascade then sees the item), and an assignment waits for an uncommitted
 * deletion and fails with SQL state 23503, answered with 400 {@code unknown_person}.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class TodoRaceAdversaryComponentTest {

    private static final PersonRef BEN = PersonRef.person(2);

    @Module
    @Classes(cdi = true, value = {
            TodoModule.class, JpaTodoRepository.class, TodoFacade.class, TodoPersonHook.class, TodoListWidget.class,
            TodoApi.class,
            ComponentDoubles.Infrastructure.class, ComponentDoubles.TestClock.class, ComponentDoubles.Persons.class,
            ComponentDoubles.Tx.class})
    public WebApp app() {
        return new WebApp().contextRoot("todo-adversary");
    }

    @Module
    public Persistence persistence() throws Exception {
        return JaxbPersistenceFactory.getPersistence(Persistence.class,
                TodoModule.class.getResource("/META-INF/persistence.xml"));
    }

    @Configuration
    public Properties configuration() {
        // one PostgreSQL database per test class (one server per test JVM, see TestPostgres)
        Properties p = TestPostgres.database(getClass()).openEjbProperties(16);
        return p;
    }

    @Inject
    private ComponentDoubles.Infrastructure infrastructure;
    @Inject
    private Jdbc jdbc;
    @Inject
    private ComponentDoubles.TestClock clock;
    @Inject
    private ComponentDoubles.Tx tx;
    @Inject
    private TodoFacade todos;
    @Inject
    private TodoPersonHook hook;
    @Inject
    private TodoApi api;
    @Inject
    private JpaTodoRepository repository;

    @BeforeEach
    void clean() {
        infrastructure.migrate();
        jdbc.update("DELETE FROM todo_item");
        jdbc.update("DELETE FROM core_person");
        jdbc.update("INSERT INTO core_person (id, name, sort_order) VALUES (1, 'Anna', 0), (2, 'Ben', 1)");
        clock.set(Instant.parse("2026-12-09T16:30:00Z"));
    }

    private long orphans() {
        return jdbc.queryOne("SELECT COUNT(*) FROM todo_item t WHERE t.person_id IS NOT NULL AND NOT EXISTS "
                + "(SELECT 1 FROM core_person p WHERE p.id = t.person_id)", rows -> rows.getLong(1)).orElseThrow();
    }

    /** The core's deletion: hooks first, then the row, one transaction (PersonService#delete). */
    private Object deleteBen() {
        return tx.call(() -> {
            hook.onPersonDeleted(2, PersonDeletionPolicy.MOVE_TO_SHARED);
            jdbc.update("DELETE FROM core_person WHERE id = 2");
            return null;
        });
    }

    /**
     * Phone A adds a to-do for Ben (transaction still open), phone B deletes Ben and commits, then A commits.
     * Expected: the item ends up shared (FK SET NULL), or one side fails; never an orphan.
     */
    @Test
    void aCreateForAPersonRacingItsDeletionNeverLeavesAnOrphan() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        Future<?> create = pool.submit(() -> tx.call(() -> {
            todos.create(BEN, TodoContent.of("Fahrrad aufpumpen"));
            inserted.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        assertThat(inserted.await(20, TimeUnit.SECONDS)).isTrue();
        Future<?> delete = pool.submit(this::deleteBen);
        try {
            delete.get(3, TimeUnit.SECONDS); // may block on a lock; that would be fine
        } catch (TimeoutException blocked) {
            // the deletion waits for the creating transaction: release it below
        } catch (Exception e) {
            failures.add(e);
        }
        release.countDown();
        for (Future<?> f : List.of(create, delete)) {
            try {
                f.get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                failures.add(e);
            }
        }
        pool.shutdown();

        assertThat(orphans()).as("to-dos pointing at a deleted person (failures: %s)", failures).isZero();
    }

    /**
     * Phone B deletes Ben (transaction still open), phone A adds a to-do for Ben and commits after B.
     * Expected: never an orphan.
     */
    @Test
    void aCreateWhileThePersonDeletionIsUncommittedNeverLeavesAnOrphan() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch deleted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        Future<?> delete = pool.submit(() -> tx.call(() -> {
            hook.onPersonDeleted(2, PersonDeletionPolicy.MOVE_TO_SHARED);
            jdbc.update("DELETE FROM core_person WHERE id = 2");
            deleted.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        assertThat(deleted.await(20, TimeUnit.SECONDS)).isTrue();
        Future<?> create = pool.submit(() -> api.create(
                "{\"personId\":\"2\",\"title\":\"Fahrrad aufpumpen\"}".getBytes(StandardCharsets.UTF_8)));
        try {
            create.get(3, TimeUnit.SECONDS);
        } catch (TimeoutException blocked) {
            // waits for the deleting transaction
        } catch (Exception e) {
            failures.add(e);
        }
        release.countDown();
        for (Future<?> f : List.of(delete, create)) {
            try {
                f.get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                failures.add(e);
            }
        }
        pool.shutdown();

        assertThat(orphans()).as("to-dos pointing at a deleted person (failures: %s)", failures).isZero();
        // M6c: the deletion committed first, so the assignment loses with 400 unknown_person (not a 500)
        assertThat(failures).singleElement().satisfies(e -> assertThat(e.getCause())
                .isInstanceOfSatisfying(dev.inkboard.spi.web.ApiError.class, error -> {
                    assertThat(error.status()).isEqualTo(400);
                    assertThat(error.code()).isEqualTo("unknown_person");
                    assertThat(error.details()).containsExactly("personId: no such person");
                }));
    }

    /**
     * A reassignment Anna to Ben (uncommitted) while Ben is deleted: same race through PUT with personId.
     */
    @Test
    void aReassignmentRacingThePersonDeletionNeverLeavesAnOrphan() throws Exception {
        long id = todos.create(PersonRef.person(1), TodoContent.of("Müll rausbringen")).id();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch moved = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        Future<?> reassign = pool.submit(() -> tx.call(() -> {
            todos.update(id, 0, TodoContent.of("Müll rausbringen"), BEN);
            moved.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        assertThat(moved.await(20, TimeUnit.SECONDS)).isTrue();
        Future<?> delete = pool.submit(this::deleteBen);
        try {
            delete.get(3, TimeUnit.SECONDS);
        } catch (TimeoutException blocked) {
            // fine
        } catch (Exception e) {
            failures.add(e);
        }
        release.countDown();
        for (Future<?> f : List.of(reassign, delete)) {
            try {
                f.get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                failures.add(e);
            }
        }
        pool.shutdown();

        assertThat(orphans()).as("to-dos pointing at a deleted person (failures: %s)", failures).isZero();
    }

    /**
     * MINOR (fixed in M6 round 1, no longer opt-in): a plain read ({@code GET /api/admin/todos/{id}}) goes through
     * {@code JpaTodoRepository#findById}, which takes {@code SELECT ... FOR UPDATE} on the owner's whole
     * list. A read therefore waits for any writer of that list (and blocks writers itself) and ends in a
     * 409 "busy" after the lock timeout instead of answering from the committed state (MVCC).
     * Expected: 200 with the committed item, without waiting.
     */
    @Test
    void aPlainGetDoesNotWaitForTheListLockOfAWriter() throws Exception {
        long id = todos.create(PersonRef.person(1), TodoContent.of("Lesen")).id();
        ExecutorService pool = Executors.newFixedThreadPool(1);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> writer = pool.submit(() -> tx.call(() -> {
            repository.findByOwnerForUpdate(PersonRef.person(1));
            locked.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();
        long t0 = System.nanoTime();
        int status;
        try {
            status = api.get(Long.toString(id)).status();
        } finally {
            release.countDown();
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        writer.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        assertThat(status).isEqualTo(200);
        assertThat(ms).as("GET waited for a writer's list lock").isLessThan(500);
    }
}
