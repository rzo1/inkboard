package dev.inkboard.todo.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Every use case locks all lists it touches before it reads, in the global order (shared first, then persons by
 * ascending id); the JPA repository takes the locks of one call in that order. Together: no lock-order deadlock
 * between crossing reassignments or a person deletion and a reassignment.
 */
class ListLockOrderTest {

    /** Records the lock calls and, for every lock call after the first, the lists already held. */
    static final class Recording extends InMemoryTodoRepository {
        final List<List<PersonRef>> calls = new ArrayList<>();

        @Override
        public void lockLists(Collection<PersonRef> owners) {
            calls.add(owners.stream().distinct().sorted(LOCK_ORDER).toList());
        }
    }

    private static final PersonRef ANNA = PersonRef.person(1);
    private static final PersonRef BEN = PersonRef.person(2);

    private final Recording repository = new Recording();
    private final TodoService service = new TodoService(repository,
            Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void theOrderIsSharedFirstThenPersonsAscending() {
        List<PersonRef> owners = new ArrayList<>(List.of(PersonRef.person(12), PersonRef.SHARED, BEN,
                PersonRef.person(3)));
        owners.sort(TodoRepository.LOCK_ORDER);
        assertThat(owners).containsExactly(PersonRef.SHARED, BEN, PersonRef.person(3), PersonRef.person(12));
    }

    @Test
    void aReassignmentLocksBothListsInOneCallBeforeItWrites() {
        long bens = service.create(BEN, TodoContent.of("Fahrrad")).id();
        repository.calls.clear();
        service.reassign(bens, 0, ANNA);
        assertThat(repository.calls.getFirst()).containsExactly(ANNA, BEN);
        // every later call only re-locks lists already held
        assertThat(repository.calls).allSatisfy(call -> assertThat(List.of(ANNA, BEN)).containsAll(call));
    }

    @Test
    void aPersonDeletionLocksTheSharedListFirst() {
        service.create(ANNA, TodoContent.of("Müll"));
        repository.calls.clear();
        service.onPersonDeleted(ANNA, PersonDeletionPolicy.MOVE_TO_SHARED);
        assertThat(repository.calls.getFirst()).containsExactly(PersonRef.SHARED, ANNA);
        assertThat(repository.calls).allSatisfy(
                call -> assertThat(List.of(PersonRef.SHARED, ANNA)).containsAll(call));
    }
}
