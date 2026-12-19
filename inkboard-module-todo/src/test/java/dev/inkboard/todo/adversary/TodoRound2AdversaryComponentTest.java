package dev.inkboard.todo.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import dev.inkboard.testsupport.TestPostgres;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.todo.TodoModule;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.persistence.JpaTodoRepository;
import dev.inkboard.todo.service.TodoFacade;
import dev.inkboard.todo.service.TodoPersonHook;
import dev.inkboard.todo.testsupport.ComponentDoubles;
import dev.inkboard.todo.web.TodoApi;
import dev.inkboard.todo.widget.TodoListWidget;
import dev.inkboard.todo.widget.TodoWidgetConfig;
import dev.inkboard.todo.widget.TodoWidgetView;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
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
 * Adversary, M6 round 2: checks of the round-1 fixes (unlocked reads, respaced ties, consistent 409
 * {@code current}) under concurrency. These pass on the fixed code and guard against regressions.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class TodoRound2AdversaryComponentTest {

    @Module
    @Classes(cdi = true, value = {
            TodoModule.class, JpaTodoRepository.class, TodoFacade.class, TodoPersonHook.class, TodoListWidget.class,
            TodoApi.class,
            ComponentDoubles.Infrastructure.class, ComponentDoubles.TestClock.class, ComponentDoubles.Persons.class,
            ComponentDoubles.Tx.class})
    public WebApp app() {
        return new WebApp().contextRoot("todo-adversary-r2");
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

    private static byte[] json(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** Many phones add the first items of an empty list at once, then more: no 409/500, order total and shared. */
    @Test
    void concurrentCreatesInAnEmptyListAllSucceedAndTiesAreRespaced() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            int n = t;
            futures.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < 3; i++) {
                    try {
                        statuses.add(api.create(json("{\"title\":\"Item " + n + "-" + i + "\"}")).status());
                    } catch (RuntimeException e) {
                        failures.add(e);
                    }
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(120, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertThat(failures).isEmpty();
        assertThat(statuses).hasSize(threads * 3).allMatch(status -> status == 201);

        // one more append respaces any remaining ties
        todos.create(PersonRef.SHARED, TodoContent.of("Danach"));
        List<TodoItem> list = todos.items(List.of(PersonRef.SHARED), TodoFacade.Status.ALL);
        assertThat(list).hasSize(threads * 3 + 1);
        assertThat(list.stream().map(TodoItem::position).distinct().count()).isEqualTo(list.size());

        // the widget (no due dates, no priorities) shows the same order as the PWA list
        TodoWidgetView view = todos.view(new TodoWidgetConfig(Set.of(), 100,
                dev.inkboard.todo.widget.DoneDisplay.HIDE, 24, 7), clock.instant(), ZoneId.of("Europe/Berlin"));
        assertThat(view.rows().stream().map(TodoWidgetView.Row::id).toList())
                .containsExactlyElementsOf(list.stream().map(TodoItem::id).toList());
    }

    /** {@code GET /lists} (the PWA's reload) answers while a writer holds the list lock. */
    @Test
    void theListsGetDoesNotWaitForAWriter() throws Exception {
        todos.create(PersonRef.person(1), TodoContent.of("Lesen"));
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
        int lists;
        int items;
        try {
            lists = api.lists(null).status();
            items = api.list(List.of("1"), "open").status();
        } finally {
            release.countDown();
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        writer.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        assertThat(lists).isEqualTo(200);
        assertThat(items).isEqualTo(200);
        assertThat(ms).isLessThan(500);
    }

    /**
     * Phone B edits while phone A's edit holds the lock (uncommitted). After A commits, B's request
     * (sent with the version both saw) is a 409 whose {@code current} is A's committed state.
     */
    @Test
    void aConflictWaitingForAWriterReportsTheWritersCommittedState() throws Exception {
        long id = todos.create(PersonRef.person(1), TodoContent.of("Alt")).id();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<?> writer = pool.submit(() -> tx.call(() -> {
            todos.update(id, 0, TodoContent.of("Von A"), null);
            locked.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        assertThat(locked.await(20, TimeUnit.SECONDS)).isTrue();
        Future<TodoApi.Result> b = pool.submit(() -> api.update(Long.toString(id), "\"0\"",
                json("{\"title\":\"Von B\"}")));
        Thread.sleep(200);
        release.countDown();
        writer.get(30, TimeUnit.SECONDS);
        TodoApi.Result result = b.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        assertThat(result.status()).isEqualTo(409);
        assertThat(result.json()).contains("\"title\":\"Von A\"").contains("\"version\":1");
        assertThat(todos.get(id).title()).isEqualTo("Von A");
    }
}
