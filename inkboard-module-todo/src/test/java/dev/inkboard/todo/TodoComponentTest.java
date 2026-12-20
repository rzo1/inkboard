package dev.inkboard.todo;

import static org.assertj.core.api.Assertions.assertThat;
import dev.inkboard.testsupport.TestPostgres;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonUsage;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.RenderTarget;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.todo.domain.DueDate;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.Priority;
import dev.inkboard.todo.domain.TodoConflictException;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.domain.TodoMove;
import dev.inkboard.todo.persistence.JpaTodoRepository;
import dev.inkboard.todo.service.TodoFacade;
import dev.inkboard.todo.service.TodoPersonHook;
import dev.inkboard.todo.testsupport.ComponentDoubles;
import dev.inkboard.todo.web.TodoApi;
import dev.inkboard.todo.widget.TodoListWidget;
import dev.inkboard.todo.widget.TodoWidgetConfig;
import dev.inkboard.todo.widget.TodoWidgetView;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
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
 * The TODO module as an ApplicationComposer application: real CDI, JTA, the module's OpenJPA
 * persistence unit and Flyway migration on PostgreSQL, TestPostgres (with a stub {@code core_person} table as the
 * foreign key target), the real repository, facade, person hook, REST resource and widget.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class TodoComponentTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final PersonRef ANNA = PersonRef.person(1);
    private static final PersonRef BEN = PersonRef.person(2);

    @Module
    @Classes(cdi = true, value = {
            TodoModule.class, JpaTodoRepository.class, TodoFacade.class, TodoPersonHook.class, TodoListWidget.class,
            TodoApi.class,
            ComponentDoubles.Infrastructure.class, ComponentDoubles.TestClock.class, ComponentDoubles.Persons.class,
            ComponentDoubles.Tx.class})
    public WebApp app() {
        return new WebApp().contextRoot("todo");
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
    private ComponentDoubles.Persons persons;
    @Inject
    private ComponentDoubles.Tx tx;
    @Inject
    private JpaTodoRepository repository;
    @Inject
    private TodoFacade todos;
    @Inject
    private TodoPersonHook hook;
    @Inject
    private TodoApi resource;
    @Inject
    private TodoListWidget widget;

    @BeforeEach
    void clean() {
        infrastructure.migrate();
        jdbc.update("DELETE FROM todo_item");
        jdbc.update("DELETE FROM core_person");
        jdbc.update("INSERT INTO core_person (id, name, sort_order) VALUES (1, 'Anna', 0), (2, 'Ben', 1)");
        clock.set(Instant.parse("2026-12-09T16:30:00Z"));
    }

    private static JsonObject json(String text) {
        return Json.createReader(new StringReader(text)).readObject();
    }

    private static byte[] body(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static JsonObject entity(TodoApi.Result response) {
        return json(response.json());
    }

    private TodoItem add(PersonRef owner, String title) {
        return todos.create(owner, TodoContent.of(title));
    }

    private List<String> titles(PersonRef owner) {
        return todos.items(List.of(owner), TodoFacade.Status.ALL).stream().map(TodoItem::title).toList();
    }

    // ---- wiring and schema ------------------------------------------------------------------------

    @Test
    void anItemIsStoredWithAllItsFieldsInTheMigratedTable() {
        TodoItem item = todos.create(ANNA, new TodoContent("  Bücherei:\r\nBücher zurückgeben ", "Ausweis\r\nmitnehmen",
                DueDate.at(LocalDate.of(2026, 12, 9), LocalTime.of(18, 0)), Priority.HIGH));

        Map<String, Object> row = jdbc.queryOne("SELECT person_id, title, notes, due_date, due_minute, priority, done, "
                + "done_ms, version, row_version FROM todo_item WHERE id = ?", rows -> Map.<String, Object>of(
                        "person", rows.getLong(1), "title", rows.getString(2), "notes", rows.getString(3),
                        "due", rows.getDate(4).toLocalDate(), "minute", rows.getInt(5), "priority", rows.getString(6),
                        "done", rows.getBoolean(7), "doneMs", rows.getObject(8) == null ? "null" : rows.getObject(8),
                        "version", rows.getLong(9), "rowVersion", rows.getLong(10)), item.id()).orElseThrow();
        assertThat(row).containsEntry("person", 1L).containsEntry("title", "Bücherei: Bücher zurückgeben")
                .containsEntry("notes", "Ausweis\nmitnehmen").containsEntry("due", LocalDate.of(2026, 12, 9))
                .containsEntry("minute", 18 * 60).containsEntry("priority", "HIGH").containsEntry("done", false)
                .containsEntry("doneMs", "null").containsEntry("version", 0L);
        assertThat(todos.get(item.id())).isEqualTo(item);
        assertThat(new TodoModule().migrationLocation()).isEqualTo("db/migration/todo");
    }

    @Test
    void checkOffSetsDoneAtAndBumpsTheContentVersionMovesDoNot() {
        TodoItem a = add(ANNA, "A");
        TodoItem b = add(ANNA, "B");
        clock.set(Instant.parse("2026-12-09T17:00:00Z"));
        TodoItem done = todos.setDone(a.id(), 0, true);
        assertThat(done.done()).isTrue();
        assertThat(done.doneAt()).isEqualTo(Instant.parse("2026-12-09T17:00:00Z"));
        assertThat(done.version()).isEqualTo(1);

        TodoFacade.Moved moved = todos.move(b.id(), 0, TodoMove.top());
        assertThat(moved.item().version()).isZero();
        assertThat(moved.list()).extracting(TodoItem::title).containsExactly("B", "A");
        assertThat(todos.setDone(a.id(), 1, false).doneAt()).isNull();
    }

    // ---- compare-and-set on the row version ---------------------------------------------------------

    @Test
    void casDeleteWithAStaleRowVersionIsAConflictAndKeepsTheRow() {
        TodoItem item = add(ANNA, "Fenster putzen");
        TodoItem edited = todos.update(item.id(), 0, TodoContent.of("Fenster putzen (innen)"), null);
        assertThat(edited.rowVersion()).isGreaterThan(item.rowVersion());

        assertThatThrownBy(() -> tx.call(() -> repository.delete(item.id(), item.rowVersion())))
                .isInstanceOfSatisfying(TodoConflictException.class,
                        e -> assertThat(e.current()).hasValueSatisfying(current ->
                                assertThat(current.title()).isEqualTo("Fenster putzen (innen)")));
        assertThat(todos.find(item.id())).isPresent();

        assertThat(tx.call(() -> repository.delete(item.id(), edited.rowVersion()))).isTrue();
        assertThat(tx.call(() -> repository.delete(item.id(), edited.rowVersion()))).isFalse();
        assertThat(todos.find(item.id())).isEmpty();
    }

    @Test
    void casUpdateWithAStaleRowVersionIsAConflictAndNeverRecreatesADeletedItem() {
        TodoItem item = add(BEN, "Altglas");
        todos.move(add(BEN, "Papier").id(), 0, TodoMove.top());
        TodoItem fresh = todos.get(item.id());
        tx.call(() -> repository.update(fresh.withPosition(fresh.position() + 1)));

        assertThatThrownBy(() -> tx.call(() -> repository.update(fresh.withContent(TodoContent.of("stale")))))
                .isInstanceOf(TodoConflictException.class);
        assertThat(todos.get(item.id()).title()).isEqualTo("Altglas");

        TodoItem current = todos.get(item.id());
        assertThat(todos.delete(item.id(), current.version())).isTrue();
        assertThatThrownBy(() -> tx.call(() -> repository.update(current))).isInstanceOf(TodoConflictException.class);
        assertThat(todos.find(item.id())).isEmpty();
    }

    // ---- REST: If-Match and errors ------------------------------------------------------------------

    @Test
    void aStaleIfMatchGives409WithTheCurrentItem() {
        TodoApi.Result created = resource.create(body("{\"personId\":\"1\",\"title\":\"Geschenk für Oma Käthe\","
                + "\"due\":{\"date\":\"2026-12-12\"},\"priority\":\"high\"}"));
        assertThat(created.status()).isEqualTo(201);
        JsonObject todo = entity(created);
        String id = todo.getString("id");
        assertThat(created.etag()).isEqualTo("\"0\"");
        assertThat(todo.getString("personId")).isEqualTo("1");
        assertThat(todo.getJsonObject("due").toString()).isEqualTo("{\"date\":\"2026-12-12\",\"time\":null}");

        // phone A saves an edit with version 0
        TodoApi.Result edited = resource.update(id, "\"0\"", body("{\"title\":\"Geschenk für Oma Käthe besorgen\","
                + "\"due\":{\"date\":\"2026-12-12\",\"time\":\"10:30\"},\"priority\":\"high\"}"));
        assertThat(edited.status()).isEqualTo(200);
        assertThat(entity(edited).getInt("version")).isEqualTo(1);

        // phone B still has version 0: its edit, check-off and delete are refused with the current state
        for (TodoApi.Result stale : List.of(
                resource.update(id, "W/\"0\"", body("{\"title\":\"Geschenk\"}")),
                resource.done(id, "0", body("{\"done\":true}")),
                resource.position(id, "\"0\"", body("{\"move\":\"top\"}")),
                resource.delete(id, "\"0\""))) {
            assertThat(stale.status()).isEqualTo(409);
            JsonObject error = entity(stale);
            assertThat(error.getString("code")).isEqualTo("conflict");
            assertThat(error.getJsonObject("current").getString("title")).isEqualTo("Geschenk für Oma Käthe besorgen");
            assertThat(error.getJsonObject("current").getInt("version")).isEqualTo(1);
            assertThat(stale.etag()).isEqualTo("\"1\"");
        }
        assertThat(todos.get(Long.parseLong(id)).done()).isFalse();

        // the version may also come in the body; the current one wins
        TodoApi.Result done = resource.done(id, null, body("{\"done\":true,\"version\":1}"));
        assertThat(done.status()).isEqualTo(200);
        assertThat(entity(done).getBoolean("done")).isTrue();
        assertThat(resource.delete(id, "\"2\"").status()).isEqualTo(204);
        assertThat(resource.delete(id, "\"2\"").status()).as("already gone").isEqualTo(204);
        assertThatThrownBy(() -> resource.get(id)).isInstanceOfSatisfying(ApiError.class,
                e -> assertThat(e.status()).isEqualTo(404));
    }

    @Test
    void deleteTakesTheVersionAsAQueryParameterWhenThereIsNoIfMatch() {
        // the admin UI's API client sends no custom headers: DELETE has no body, so the version comes in the query
        String id = entity(resource.create(body("{\"title\":\"Altglas wegbringen\"}"))).getString("id");
        resource.update(id, "\"0\"", body("{\"title\":\"Altglas und Papier wegbringen\"}"));

        TodoApi.Result stale = resource.delete(id, null, "0");
        assertThat(stale.status()).isEqualTo(409);
        assertThat(entity(stale).getJsonObject("current").getInt("version")).isEqualTo(1);
        assertThat(todos.find(Long.parseLong(id))).isPresent();

        for (String invalid : List.of("", "-1", "x", "1.0", "\"1\"", "1234567890123456789")) {
            assertThatThrownBy(() -> resource.delete(id, null, invalid)).as(invalid)
                    .isInstanceOfSatisfying(ApiError.class, e -> {
                        assertThat(e.status()).isEqualTo(400);
                        assertThat(e.details()).containsExactly("version: must be the to-do's version");
                    });
        }
        // If-Match wins over the query parameter
        assertThat(resource.delete(id, "\"0\"", "1").status()).isEqualTo(409);
        assertThat(resource.delete(id, null, " 1 ").status()).isEqualTo(204);
        assertThat(todos.find(Long.parseLong(id))).isEmpty();
        assertThat(resource.delete(id, null, "1").status()).as("already gone").isEqualTo(204);
    }

    @Test
    void mutationsWithoutAVersionAreRefusedAndInvalidInputNamesTheField() {
        String id = entity(resource.create(body("{\"title\":\"Einkaufen\"}"))).getString("id");
        assertThat(todos.get(Long.parseLong(id)).owner()).isEqualTo(PersonRef.SHARED);

        assertThatThrownBy(() -> resource.delete(id, null)).isInstanceOfSatisfying(ApiError.class,
                e -> assertThat(e.status()).isEqualTo(428));
        assertThatThrownBy(() -> resource.update(id, null, body("{\"title\":\"x\"}"))).isInstanceOfSatisfying(
                ApiError.class, e -> assertThat(e.status()).isEqualTo(428));
        assertThatThrownBy(() -> resource.delete(id, "*")).isInstanceOfSatisfying(ApiError.class,
                e -> assertThat(e.status()).isEqualTo(400));

        assertThatThrownBy(() -> resource.create(body("{\"title\":\"\\u200b \",\"personId\":\"x\","
                + "\"due\":{\"date\":\"2026-02-30\"},\"priority\":\"urgent\"}")))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.details()).anyMatch(d -> d.startsWith("title:"))
                        .anyMatch(d -> d.startsWith("personId:")).anyMatch(d -> d.startsWith("due.date:"))
                        .anyMatch(d -> d.startsWith("priority:")));
        assertThatThrownBy(() -> resource.create(body("{\"title\":\"a\\u0000b\"}")))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.details()).singleElement()
                        .satisfies(d -> assertThat(d).startsWith("title:")));
        assertThatThrownBy(() -> resource.create(body("{\"title\":\"x\",\"due\":{\"date\":\"2026-12-10\","
                + "\"time\":\"24:00\"}}"))).isInstanceOfSatisfying(ApiError.class,
                        e -> assertThat(e.details()).containsExactly("due.time: must be a time HH:mm (00:00 to 23:59) or null"));
        assertThatThrownBy(() -> resource.create(body("{\"title\":\"x\",\"personId\":\"77\"}")))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.details())
                        .containsExactly("personId: no such person"));
        assertThatThrownBy(() -> resource.position(id, "\"0\"", body("{\"move\":\"before\"}")))
                .isInstanceOf(ApiError.class);
        assertThatThrownBy(() -> resource.list(List.of("anna"), null)).isInstanceOf(ApiError.class);
        assertThatThrownBy(() -> resource.get("-1")).isInstanceOfSatisfying(ApiError.class,
                e -> assertThat(e.status()).isEqualTo(404));
    }

    @Test
    void listsPerPersonAndSharedWithFilters() {
        add(ANNA, "A1");
        TodoItem a2 = add(ANNA, "A2");
        add(BEN, "B1");
        add(PersonRef.SHARED, "S1");
        todos.setDone(a2.id(), 0, true);

        JsonObject lists = json("{\"l\":" + resource.lists("open").json() + "}");
        assertThat(lists.getJsonArray("l")).hasSize(3);
        assertThat(lists.getJsonArray("l").getJsonObject(0).toString()).contains("\"personId\":\"1\"", "\"open\":1",
                "\"done\":1", "A1").doesNotContain("A2");
        assertThat(lists.getJsonArray("l").getJsonObject(2).isNull("personId")).isTrue();

        String annaDone = resource.list(List.of("1"), "done").json();
        assertThat(annaDone).contains("A2").doesNotContain("A1", "B1");
        String benAndShared = resource.list(List.of("2", "shared"), "all").json();
        assertThat(benAndShared).contains("B1", "S1").doesNotContain("A1");
        assertThat(resource.list(List.of(), null).json()).contains("A1", "A2", "B1", "S1");
    }

    @Test
    void editingCanReassignTheOwnerToTheEndOfTheOtherList() {
        add(BEN, "B1");
        TodoItem item = add(ANNA, "Zahnarzt");
        TodoApi.Result moved = resource.update(item.id().toString(), "\"0\"",
                body("{\"title\":\"Zahnarzt\",\"personId\":\"2\"}"));
        assertThat(moved.status()).isEqualTo(200);
        assertThat(entity(moved).getString("personId")).isEqualTo("2");
        assertThat(titles(BEN)).containsExactly("B1", "Zahnarzt");
        TodoApi.Result shared = resource.update(item.id().toString(), "\"1\"", body("{\"title\":\"Zahnarzt\",\"personId\":null}"));
        assertThat(entity(shared).isNull("personId")).isTrue();
    }

    // ---- concurrent reorder ---------------------------------------------------------------------------

    @Test
    void concurrentReordersSerializeAndNeverLoseOrDuplicateItems() throws Exception {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            ids.add(add(ANNA, "Aufgabe " + i).id());
        }
        TodoItem other = add(ANNA, "wird abgehakt");
        int threads = 6;
        int movesPerThread = 15;
        ExecutorService pool = Executors.newFixedThreadPool(threads + 1);
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            Random random = new Random(t);
            futures.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < movesPerThread; i++) {
                    long id = ids.get(random.nextInt(ids.size()));
                    long anchor = ids.get(random.nextInt(ids.size()));
                    TodoMove move = switch (random.nextInt(4)) {
                        case 0 -> TodoMove.top();
                        case 1 -> TodoMove.bottom();
                        case 2 -> anchor == id ? TodoMove.top() : TodoMove.before(anchor);
                        default -> anchor == id ? TodoMove.bottom() : TodoMove.after(anchor);
                    };
                    try {
                        // moves never change the content version: every client sends 0
                        todos.move(id, 0, move);
                    } catch (RuntimeException e) {
                        failures.add(e);
                    }
                }
                return null;
            }));
        }
        // meanwhile another phone checks an untouched item off: no spurious conflict
        futures.add(pool.submit(() -> {
            start.await();
            todos.setDone(other.id(), 0, true);
            return null;
        }));
        start.countDown();
        for (Future<?> future : futures) {
            future.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(failures).isEmpty();
        List<TodoItem> list = todos.items(List.of(ANNA), TodoFacade.Status.ALL);
        assertThat(list).hasSize(13);
        Set<Long> seen = new HashSet<>();
        list.forEach(item -> seen.add(item.id()));
        assertThat(seen).hasSize(13).containsAll(ids).contains(other.id());
        assertThat(list.stream().map(TodoItem::position).distinct().count()).isEqualTo(13);
        assertThat(todos.get(other.id()).done()).isTrue();
        assertThat(list.stream().filter(item -> item.id() != other.id().longValue()))
                .allSatisfy(item -> assertThat(item.version()).isZero());
    }

    // ---- persons ----------------------------------------------------------------------------------------

    @Test
    void deletingAPersonMovesTheirTodosToTheEndOfTheSharedList() {
        add(PersonRef.SHARED, "S1");
        TodoItem a1 = add(ANNA, "A1");
        add(ANNA, "A2");
        todos.setDone(a1.id(), 0, true);

        List<PersonUsage> usage = hook.usage(1);
        assertThat(usage).singleElement().satisfies(u -> {
            assertThat(u.moduleId()).isEqualTo("todo");
            assertThat(u.count()).isEqualTo(2);
        });
        assertThat(hook.usage(2)).isEmpty();

        tx.call(() -> {
            hook.onPersonDeleted(1, PersonDeletionPolicy.MOVE_TO_SHARED);
            jdbc.update("DELETE FROM core_person WHERE id = 1");
            return null;
        });

        List<TodoItem> shared = todos.items(List.of(PersonRef.SHARED), TodoFacade.Status.ALL);
        assertThat(shared).extracting(TodoItem::title).containsExactly("S1", "A1", "A2");
        assertThat(shared.get(1).done()).isTrue();
        assertThat(shared.get(1).version()).isEqualTo(2);
        assertThat(titles(ANNA)).isEmpty();
    }

    @Test
    void deletingAPersonWithItemsDeleteRemovesOnlyTheirTodos() {
        add(PersonRef.SHARED, "S1");
        add(ANNA, "A1");
        add(BEN, "B1");

        tx.call(() -> {
            hook.onPersonDeleted(1, PersonDeletionPolicy.DELETE_ITEMS);
            jdbc.update("DELETE FROM core_person WHERE id = 1");
            return null;
        });

        assertThat(todos.items(List.of(), TodoFacade.Status.ALL)).extracting(TodoItem::title)
                .containsExactlyInAnyOrder("S1", "B1");
    }

    @Test
    void theForeignKeyMakesItemsOfAPersonDeletedWithoutTheHookSharedAndRefusesUnknownOwners() {
        TodoItem item = add(BEN, "B1");
        // the core deletes the row (e.g. a hook-less path or a racing assignment): ON DELETE SET NULL
        jdbc.update("DELETE FROM core_person WHERE id = 2");

        assertThat(todos.get(item.id()).owner()).isEqualTo(PersonRef.SHARED);
        assertThatThrownBy(() -> tx.call(() -> repository.update(todos.get(item.id()).withOwner(BEN, 1))))
                .isInstanceOfSatisfying(IllegalArgumentException.class,
                        e -> assertThat(e.getMessage()).isEqualTo("personId: no such person"));
        assertThat(todos.get(item.id()).owner()).isEqualTo(PersonRef.SHARED);
        assertThatThrownBy(() -> todos.create(BEN, TodoContent.of("x"))).isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * Adversary M6 round 1, MINOR 3: items the foreign key moves to shared keep their positions and
     * collide with the shared list's; the order stays total (position, id) and the next append
     * respaces the list, so every position is unique again.
     */
    @Test
    void itemsTheForeignKeyMovesToSharedAreRespacedByTheNextAppend() {
        add(PersonRef.SHARED, "S1");
        add(PersonRef.SHARED, "S2");
        add(BEN, "B1");
        add(BEN, "B2");
        jdbc.update("DELETE FROM core_person WHERE id = 2"); // without the hook: ON DELETE SET NULL
        List<Long> collided = jdbc.query("SELECT sort_position FROM todo_item WHERE person_id IS NULL",
                rows -> rows.getLong(1));
        assertThat(collided).hasSize(4);
        assertThat(new java.util.HashSet<>(collided)).as("precondition: positions collide").hasSize(2);

        add(PersonRef.SHARED, "S3");

        List<Long> positions = jdbc.query("SELECT sort_position FROM todo_item WHERE person_id IS NULL",
                rows -> rows.getLong(1));
        assertThat(positions).hasSize(5).doesNotHaveDuplicates();
        assertThat(todos.items(List.of(PersonRef.SHARED), TodoFacade.Status.ALL)).extracting(TodoItem::title)
                .containsExactly("S1", "B1", "S2", "B2", "S3");
    }

    // ---- widget on the database ---------------------------------------------------------------------

    @Test
    void theWidgetShowsOnlyTheSelectedPersonsOpenTodosOverdueHighlighted() {
        TodoItem overdue = todos.create(ANNA, new TodoContent("Zahnarzt anrufen", null,
                DueDate.on(LocalDate.of(2026, 12, 8)), Priority.NORMAL));
        todos.create(ANNA, new TodoContent("Bücherei", null, DueDate.at(LocalDate.of(2026, 12, 9), LocalTime.of(18, 0)),
                Priority.HIGH));
        TodoItem done = add(ANNA, "Müll");
        todos.setDone(done.id(), 0, true);
        add(BEN, "Fahrrad");
        add(PersonRef.SHARED, "Einkaufen");

        RenderContext ctx = RenderContext.builder(new RenderTarget(1072, 1448, 0, 16, Locale.GERMAN, BERLIN, null, null))
                .clock(Clock.fixed(Instant.parse("2026-12-09T16:30:00Z"), ZoneOffset.UTC))
                .persons(persons.persons()).build();
        JsonObject config = widget.configSchema().resolve(json("{\"persons\":[\"1\"],\"includeShared\":false}"));
        TodoWidgetConfig widgetConfig = TodoListWidget.toConfig(config, ctx).orElseThrow();
        TodoWidgetView view = todos.view(widgetConfig, ctx.clock().instant(), BERLIN);

        assertThat(view.rows()).extracting(TodoWidgetView.Row::title).containsExactly("Zahnarzt anrufen", "Bücherei");
        assertThat(view.rows().getFirst().highlighted()).isTrue();
        assertThat(view.rows().getFirst().id()).isEqualTo(overdue.id());
        assertThat(view.rows().get(1).highlighted()).isFalse();

        // the real widget renders it from the database and reports its data time
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(600, 400,
                java.awt.image.BufferedImage.TYPE_BYTE_GRAY);
        java.awt.Graphics2D g = image.createGraphics();
        widget.render(g, new java.awt.Rectangle(0, 0, 600, 400), config, ctx);
        g.dispose();
        assertThat(ctx.dataReports()).extracting(report -> report.sourceId()).containsExactly("todo");
    }
}
