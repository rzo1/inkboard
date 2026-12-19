package dev.inkboard.todo.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.testsupport.TestPostgres;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
 * ADVERSARY M9 [MINOR]: the TODO lock order is "list first" (JpaTodoRepository#findByIdForUpdate), but a
 * reassignment ({@code PUT /api/admin/todos/{id}} with another {@code personId}) locks the item's own list and
 * then the target list ({@code TodoService#appendPosition}). Two phones moving one item Anna -> Ben and another
 * Ben -> Anna at the same moment take the two list locks in opposite order: PostgreSQL detects the deadlock
 * (40P01) and one request fails with 409 "busy, please retry" although nothing conflicts. The same pair exists
 * between a person deletion (person list, then shared list) and a reassignment shared -> that person.
 *
 * <p>Expected: both reassignments commit (lock both lists in one global order, e.g. by owner id with shared
 * first, before reading).
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class M9CrossReassignDeadlockAdversaryComponentTest {

    private static final PersonRef ANNA = PersonRef.person(1);
    private static final PersonRef BEN = PersonRef.person(2);

    @Module
    @Classes(cdi = true, value = {
            TodoModule.class, JpaTodoRepository.class, TodoFacade.class, TodoPersonHook.class, TodoListWidget.class,
            TodoApi.class,
            ComponentDoubles.Infrastructure.class, ComponentDoubles.TestClock.class, ComponentDoubles.Persons.class,
            ComponentDoubles.Tx.class})
    public WebApp app() {
        return new WebApp().contextRoot("todo-adversary-m9");
    }

    @Module
    public Persistence persistence() throws Exception {
        return JaxbPersistenceFactory.getPersistence(Persistence.class,
                TodoModule.class.getResource("/META-INF/persistence.xml"));
    }

    @Configuration
    public Properties configuration() {
        return TestPostgres.database(getClass()).openEjbProperties(16);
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
    private JpaTodoRepository repository;

    @BeforeEach
    void clean() {
        infrastructure.migrate();
        jdbc.update("DELETE FROM todo_item");
        jdbc.update("DELETE FROM core_person");
        jdbc.update("INSERT INTO core_person (id, name, sort_order) VALUES (1, 'Anna', 0), (2, 'Ben', 1)");
        clock.set(Instant.parse("2026-12-09T16:30:00Z"));
    }

    @Test
    void twoCrossingReassignmentsBothCommit() throws Exception {
        long annas = todos.create(ANNA, TodoContent.of("Müll rausbringen")).id();
        long bens = todos.create(BEN, TodoContent.of("Fahrrad aufpumpen")).id();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        // both requests have read (and locked) their item's own list, as the first step of the use case does
        CyclicBarrier bothRead = new CyclicBarrier(2);
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        Future<?> annaToBen = pool.submit(() -> tx.call(() -> {
            repository.findByIdForUpdate(annas);
            await(bothRead);
            return todos.update(annas, 0, TodoContent.of("Müll rausbringen"), BEN);
        }));
        Future<?> benToAnna = pool.submit(() -> tx.call(() -> {
            repository.findByIdForUpdate(bens);
            await(bothRead);
            return todos.update(bens, 0, TodoContent.of("Fahrrad aufpumpen"), ANNA);
        }));
        for (Future<?> f : List.of(annaToBen, benToAnna)) {
            try {
                f.get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                failures.add(e.getCause() == null ? e : e.getCause());
            }
        }
        pool.shutdown();
        assertThat(failures).as("two reassignments that do not conflict").isEmpty();
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
