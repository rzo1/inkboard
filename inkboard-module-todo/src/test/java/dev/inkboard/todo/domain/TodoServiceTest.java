package dev.inkboard.todo.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TodoServiceTest {

    private static final PersonRef ANNA = PersonRef.person(1);
    private static final PersonRef BEN = PersonRef.person(2);
    private static final Instant T0 = Instant.parse("2026-12-09T16:30:00Z");

    private InMemoryTodoRepository repo;
    private MutableClock clock;
    private TodoService service;

    @BeforeEach
    void setUp() {
        repo = new InMemoryTodoRepository();
        clock = new MutableClock(T0);
        service = new TodoService(repo, clock);
    }

    private List<String> titles(PersonRef owner) {
        return service.list(owner).stream().map(TodoItem::title).toList();
    }

    /** The version a client with an up-to-date view would send. */
    private long v(long id) {
        return service.get(id).version();
    }

    private long create(PersonRef owner, String title) {
        return service.create(owner, TodoContent.of(title)).id();
    }

    @Test
    void createAppendsWithGapPositionsAndCreationTime() {
        TodoItem a = service.create(ANNA, TodoContent.of("A"));
        TodoItem b = service.create(ANNA, TodoContent.of("B"));
        TodoItem shared = service.create(PersonRef.SHARED, TodoContent.of("S"));

        assertThat(a.position()).isEqualTo(TodoOrdering.GAP);
        assertThat(b.position()).isEqualTo(2 * TodoOrdering.GAP);
        assertThat(shared.position()).isEqualTo(TodoOrdering.GAP);
        assertThat(a.createdAt()).isEqualTo(T0);
        assertThat(a.done()).isFalse();
        assertThat(titles(ANNA)).containsExactly("A", "B");
        assertThat(titles(PersonRef.SHARED)).containsExactly("S");
        assertThat(titles(BEN)).isEmpty();
    }

    @Test
    void editReplacesContentAndKeepsTheRest() {
        long id = create(ANNA, "Zahnarzt");
        service.checkOff(id, v(id));
        TodoContent changed = new TodoContent("Zahnarzt anrufen", "Praxis Dr. Müller",
                DueDate.on(LocalDate.of(2026, 12, 10)), Priority.HIGH);

        TodoItem edited = service.edit(id, v(id), changed);

        assertThat(edited.content()).isEqualTo(changed);
        assertThat(edited.owner()).isEqualTo(ANNA);
        assertThat(edited.done()).isTrue();
        assertThat(edited.position()).isEqualTo(TodoOrdering.GAP);
        assertThat(service.get(id)).isEqualTo(edited);
        assertThatThrownBy(() -> service.edit(999, 0, changed)).isInstanceOf(TodoNotFoundException.class);
    }

    @Test
    void checkOffAndUncheckAreIdempotent() {
        long id = create(BEN, "Altglas");
        clock.set(T0.plusSeconds(60));
        TodoItem done = service.checkOff(id, v(id));
        assertThat(done.done()).isTrue();
        assertThat(done.doneAt()).isEqualTo(T0.plusSeconds(60));

        clock.set(T0.plusSeconds(600));
        assertThat(service.checkOff(id, v(id)).doneAt()).isEqualTo(T0.plusSeconds(60));

        TodoItem open = service.uncheck(id, v(id));
        assertThat(open.done()).isFalse();
        assertThat(open.doneAt()).isNull();
        assertThat(service.uncheck(id, v(id))).isEqualTo(open);
    }

    @Test
    void delete() {
        long id = create(ANNA, "x");
        assertThat(service.delete(id, v(id))).isTrue();
        assertThat(service.delete(id, 0)).isFalse(); // already gone: idempotent, no version needed
        assertThatThrownBy(() -> service.get(id)).isInstanceOf(TodoNotFoundException.class);
        assertThatThrownBy(() -> service.checkOff(id, v(id))).isInstanceOf(TodoNotFoundException.class);
    }

    @Test
    void movesToTopBottomBeforeAndAfterWritingOneRow() {
        long a = create(ANNA, "A");
        long b = create(ANNA, "B");
        long c = create(ANNA, "C");
        long d = create(ANNA, "D");
        int updates = repo.updates.get();

        service.move(d, v(d), TodoMove.top());
        assertThat(titles(ANNA)).containsExactly("D", "A", "B", "C");
        service.move(d, v(d), TodoMove.bottom());
        assertThat(titles(ANNA)).containsExactly("A", "B", "C", "D");
        service.move(a, v(a), TodoMove.after(c));
        assertThat(titles(ANNA)).containsExactly("B", "C", "A", "D");
        service.move(d, v(d), TodoMove.before(b));
        assertThat(titles(ANNA)).containsExactly("D", "B", "C", "A");
        assertThat(repo.updates.get() - updates).isEqualTo(4);
    }

    @Test
    void moveToTheCurrentPlaceWritesNothing() {
        long a = create(ANNA, "A");
        long b = create(ANNA, "B");
        int updates = repo.updates.get();

        service.move(b, v(b), TodoMove.after(a));
        service.move(a, v(a), TodoMove.before(b));
        service.move(a, v(a), TodoMove.top());
        service.move(b, v(b), TodoMove.bottom());

        assertThat(repo.updates.get()).isEqualTo(updates);
        assertThatThrownBy(() -> service.move(a, v(a), TodoMove.after(a))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void renumbersWhenTheGapIsUsedUpAndKeepsTheOrder() {
        long a = create(ANNA, "A");
        create(ANNA, "B");
        // repeatedly move the last item directly after A: halves the gap each time
        for (int i = 0; i < 30; i++) {
            long last = service.list(ANNA).getLast().id();
            service.move(last, v(last), TodoMove.after(a));
            if (i == 0) {
                create(ANNA, "C");
            }
        }
        List<TodoItem> list = service.list(ANNA);
        assertThat(list).extracting(TodoItem::position).doesNotHaveDuplicates().isSorted();
        assertThat(list).allMatch(i -> i.position() > 0);
        assertThat(list).hasSize(3);
        assertThat(list.getFirst().id()).isEqualTo(a);
    }

    @Test
    void renumberIsTriggeredByAdjacentPositions() {
        long a = create(ANNA, "A");
        long b = create(ANNA, "B");
        long c = create(ANNA, "C");
        // force adjacent positions as an old or hand-edited database could have
        repo.update(service.get(b).withPosition(service.get(a).position() + 1));

        service.move(c, v(c), TodoMove.after(a));

        assertThat(titles(ANNA)).containsExactly("A", "C", "B");
        assertThat(service.list(ANNA)).extracting(TodoItem::position)
                .containsExactly(TodoOrdering.GAP, 2 * TodoOrdering.GAP, 3 * TodoOrdering.GAP);
    }

    @Test
    void duplicatePositionsStillGiveATotalOrderAndTheNextMoveRepairsThem() {
        long a = create(ANNA, "A");
        long b = create(ANNA, "B");
        long c = create(ANNA, "C");
        // as two unlocked concurrent appends could produce
        repo.update(service.get(c).withPosition(service.get(b).position()));
        assertThat(titles(ANNA)).containsExactly("A", "B", "C"); // tie broken by id, deterministic

        service.move(a, v(a), TodoMove.after(b));

        assertThat(titles(ANNA)).containsExactly("B", "A", "C");
        assertThat(service.list(ANNA)).extracting(TodoItem::position).doesNotHaveDuplicates().isSorted();
    }

    @Test
    void appendRenumbersBeforePositionsOverflow() {
        long a = create(ANNA, "A");
        repo.update(service.get(a).withPosition(Long.MAX_VALUE - 10));

        TodoItem b = service.create(ANNA, TodoContent.of("B"));

        assertThat(titles(ANNA)).containsExactly("A", "B");
        assertThat(service.get(a).position()).isEqualTo(TodoOrdering.GAP);
        assertThat(b.position()).isEqualTo(2 * TodoOrdering.GAP);
    }

    @Test
    void moveAgainstAStaleViewUsesTheCurrentOrderOrFailsCleanly() {
        long a = create(ANNA, "A");
        long b = create(ANNA, "B");
        long c = create(ANNA, "C");
        long d = create(ANNA, "D");
        // client 1 still sees A B C D; client 2 meanwhile moves D to the top and deletes B
        service.move(d, v(d), TodoMove.top());
        service.delete(b, v(b));

        // client 1: "A after C" is still meaningful and is applied to the current order
        service.move(a, v(a), TodoMove.after(c));
        assertThat(titles(ANNA)).containsExactly("D", "C", "A");

        // client 1: "C after B" refers to a deleted anchor -> conflict, nothing changes
        assertThatThrownBy(() -> service.move(c, v(c), TodoMove.after(b))).isInstanceOf(TodoConflictException.class);
        assertThat(titles(ANNA)).containsExactly("D", "C", "A");

        // anchor moved to another person's list meanwhile -> conflict as well
        service.reassign(d, v(d), BEN);
        assertThatThrownBy(() -> service.move(a, v(a), TodoMove.before(d))).isInstanceOf(TodoConflictException.class);
        assertThat(titles(ANNA)).containsExactly("C", "A");
    }

    @Test
    void staleWriteIsRejectedAndDoesNotRevertAConcurrentChange() {
        long a = create(ANNA, "A");
        TodoItem staleCopy = service.get(a);
        service.reassign(a, v(a), BEN);

        assertThatThrownBy(() -> repo.update(staleCopy.withPosition(5))).isInstanceOf(TodoConflictException.class);
        assertThat(service.get(a).owner()).isEqualTo(BEN);

        service.delete(a, v(a));
        assertThatThrownBy(() -> repo.update(staleCopy)).isInstanceOf(TodoConflictException.class);
        assertThat(repo.findById(a)).isEmpty(); // not resurrected
    }

    @Test
    void everyClientMutationWithAStaleVersionIsAConflictCarryingTheCurrentItem() {
        long id = create(ANNA, "Milch");
        long other = create(ANNA, "Brot");
        long seen = v(id);
        TodoItem current = service.edit(id, seen, TodoContent.of("Milch 2 l")); // another phone
        assertThat(current.version()).isEqualTo(seen + 1);

        List<org.junit.jupiter.api.function.Executable> staleCalls = List.of(
                () -> service.edit(id, seen, TodoContent.of("Milch 1 l")),
                () -> service.checkOff(id, seen),
                () -> service.uncheck(id, seen),
                () -> service.delete(id, seen),
                () -> service.move(id, seen, TodoMove.after(other)),
                () -> service.reassign(id, seen, BEN));
        for (var call : staleCalls) {
            assertThatThrownBy(call::execute)
                    .isInstanceOfSatisfying(TodoConflictException.class,
                            e -> assertThat(e.current()).contains(current));
        }
        assertThat(service.get(id)).isEqualTo(current);
        assertThat(titles(ANNA)).containsExactly("Milch 2 l", "Brot");
    }

    @Test
    void aReorderDoesNotChangeTheContentVersionOnlyTheRowVersion() {
        long a = create(ANNA, "A");
        long b = create(ANNA, "B");
        TodoItem form = service.get(a);
        TodoItem moved = service.move(a, form.version(), TodoMove.after(b));

        assertThat(moved.version()).isEqualTo(form.version());
        assertThat(moved.rowVersion()).isGreaterThan(form.rowVersion());
        // the form opened before the reorder is still valid: nothing in it changed
        TodoItem edited = service.edit(a, form.version(), TodoContent.of("A2"));
        assertThat(edited.title()).isEqualTo("A2");
        assertThat(edited.version()).isEqualTo(form.version() + 1);
        assertThat(titles(ANNA)).containsExactly("B", "A2");
    }

    @Test
    void contentChangesBumpTheContentVersion() {
        long a = create(ANNA, "A");
        long v0 = v(a);
        assertThat(service.checkOff(a, v0).version()).isEqualTo(v0 + 1);
        assertThat(service.uncheck(a, v0 + 1).version()).isEqualTo(v0 + 2);
        assertThat(service.reassign(a, v0 + 2, BEN).version()).isEqualTo(v0 + 3);
        assertThat(service.edit(a, v0 + 3, TodoContent.of("A")).version()).isEqualTo(v0 + 3); // no change, no write
    }

    @Test
    void exhaustedGapIsRespacedLocallyNotTheWholeList() {
        List<Long> ids = new java.util.ArrayList<>();
        for (int i = 0; i < 100; i++) {
            ids.add(create(ANNA, "item " + i));
        }
        long anchor = ids.get(50);
        // keep moving the current last item directly after item 50 until the gap there is used up
        int before = repo.updates.get();
        for (int i = 0; i < 12; i++) {
            long last = service.list(ANNA).getLast().id();
            service.move(last, v(last), TodoMove.after(anchor));
        }
        int writes = repo.updates.get() - before;

        List<TodoItem> list = service.list(ANNA);
        assertThat(list).extracting(TodoItem::position).doesNotHaveDuplicates().isSorted();
        assertThat(list).allMatch(i -> i.position() > 0);
        assertThat(list.get(50).id()).isEqualTo(anchor);
        // 12 single-row moves plus small local respacings, far below a full renumber of 100 rows
        assertThat(writes).isLessThan(40);
        // items far away from the spot were never rewritten
        assertThat(service.get(ids.get(0)).rowVersion()).isZero();
        assertThat(service.get(ids.get(10)).rowVersion()).isZero();
    }

    @Test
    void respaceKeepsTheOrderStrictlyIncreasingInEveryWindowShape() {
        List<TodoItem> items = new java.util.ArrayList<>();
        long[] positions = {1, 2, 3, 3, 4, 5, 2000, 2001};
        for (int i = 0; i < positions.length; i++) {
            items.add(new TodoItem((long) i + 1, ANNA, TodoContent.of("i" + i), false, null, positions[i], T0, 0, 0));
        }
        for (int index = 0; index < items.size(); index++) {
            List<TodoItem> respaced = TodoOrdering.respace(items, index);
            assertThat(respaced).extracting(TodoItem::id).containsExactlyElementsOf(items.stream().map(TodoItem::id).toList());
            for (int k = Math.max(0, index - 1); k < Math.min(items.size() - 1, index + 1); k++) {
                assertThat(respaced.get(k).position()).as("index %d, k %d", index, k)
                        .isLessThan(respaced.get(k + 1).position());
            }
            assertThat(respaced).allMatch(i -> i.position() > 0);
        }
    }

    @Test
    void reassignAppendsToTheOtherList() {
        long a = create(ANNA, "Anna 1");
        create(ANNA, "Anna 2");
        create(BEN, "Ben 1");

        TodoItem moved = service.reassign(a, v(a), BEN);

        assertThat(moved.owner()).isEqualTo(BEN);
        assertThat(titles(BEN)).containsExactly("Ben 1", "Anna 1");
        assertThat(titles(ANNA)).containsExactly("Anna 2");
        assertThat(service.reassign(a, v(a), BEN)).isEqualTo(moved);
        service.reassign(a, v(a), PersonRef.SHARED);
        assertThat(titles(PersonRef.SHARED)).containsExactly("Anna 1");
    }

    @Test
    void deletingAPersonMovesTheirItemsToSharedByDefault() {
        create(PersonRef.SHARED, "Einkaufen");
        create(ANNA, "Anna 1");
        long anna2 = create(ANNA, "Anna 2");
        service.checkOff(anna2, v(anna2));
        create(BEN, "Ben 1");

        PersonDeletionResult result = service.onPersonDeleted(ANNA, PersonDeletionPolicy.DEFAULT);

        assertThat(result.moved()).isEqualTo(2);
        assertThat(result.deleted()).isZero();
        assertThat(titles(ANNA)).isEmpty();
        assertThat(titles(PersonRef.SHARED)).containsExactly("Einkaufen", "Anna 1", "Anna 2");
        assertThat(service.get(anna2).done()).isTrue();
        assertThat(titles(BEN)).containsExactly("Ben 1");
        assertThat(service.list(PersonRef.SHARED)).extracting(TodoItem::position).doesNotHaveDuplicates().isSorted();
    }

    @Test
    void deletingAPersonCanDeleteTheirItems() {
        create(PersonRef.SHARED, "Einkaufen");
        create(ANNA, "Anna 1");
        create(ANNA, "Anna 2");
        create(BEN, "Ben 1");

        PersonDeletionResult result = service.onPersonDeleted(ANNA, PersonDeletionPolicy.DELETE_ITEMS);

        assertThat(result.deleted()).isEqualTo(2);
        assertThat(result.moved()).isZero();
        assertThat(repo.findAll()).extracting(TodoItem::title).containsExactlyInAnyOrder("Einkaufen", "Ben 1");
    }

    @Test
    void deletingAPersonWithoutItemsAndTheSharedListIsRejected() {
        assertThat(service.onPersonDeleted(PersonRef.person(9), PersonDeletionPolicy.MOVE_TO_SHARED).moved()).isZero();
        assertThatThrownBy(() -> service.onPersonDeleted(PersonRef.SHARED, PersonDeletionPolicy.MOVE_TO_SHARED))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void moveToSharedRenumbersASharedListNearOverflow() {
        long s = create(PersonRef.SHARED, "S");
        repo.update(service.get(s).withPosition(Long.MAX_VALUE - 5));
        create(ANNA, "A");

        service.onPersonDeleted(ANNA, PersonDeletionPolicy.MOVE_TO_SHARED);

        assertThat(titles(PersonRef.SHARED)).containsExactly("S", "A");
        assertThat(service.list(PersonRef.SHARED)).extracting(TodoItem::position)
                .containsExactly(TodoOrdering.GAP, 2 * TodoOrdering.GAP);
    }

    /** Settable clock for done-at tests. */
    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void set(Instant value) {
            now = value;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
