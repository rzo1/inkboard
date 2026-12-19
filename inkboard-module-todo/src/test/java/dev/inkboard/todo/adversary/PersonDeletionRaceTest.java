package dev.inkboard.todo.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.todo.domain.InMemoryTodoRepository;
import dev.inkboard.todo.domain.PersonDeletionPolicy;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.domain.TodoService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M4/M6 pre-work round 1 (MINOR, therefore opt-in:
 * {@code mvn verify -Dinkboard.adversary.minor=true}).
 *
 * <p>{@link TodoService#onPersonDeleted} reads the person's items once
 * ({@code findByOwnerForUpdate}) and moves exactly those. A {@code reassign} (or {@code create}) to
 * that person that commits after this read is not seen: {@code PESSIMISTIC_WRITE} locks existing rows
 * only, not the phantom row that a concurrent transaction adds (the default isolation is READ
 * COMMITTED). The item then keeps the id of a person that no longer exists: it is in no person's list
 * and not in the shared list, i.e. lost for the PWA. Nothing in the domain or in the documented
 * repository contract prevents it.
 *
 * <p>Expected: no item may stay owned by a deleted person, e.g. a {@code person_id} foreign key with
 * {@code ON DELETE SET NULL} (documented in the {@code TodoRepository} contract for M6), or the service
 * re-checks/locks the person before assigning to it.
 */
class PersonDeletionRaceTest {

    private static final PersonRef ANNA = PersonRef.person(1);

    /** Runs a "concurrent, committed" operation right after the deletion read Anna's list. */
    static final class RacingRepository extends InMemoryTodoRepository {
        volatile Runnable afterAnnaRead;

        @Override
        public List<TodoItem> findByOwnerForUpdate(PersonRef owner) {
            List<TodoItem> result = super.findByOwnerForUpdate(owner);
            Runnable hook = afterAnnaRead;
            if (hook != null && owner.equals(ANNA)) {
                afterAnnaRead = null;
                hook.run();
            }
            return result;
        }
    }

    @Test
    void itemReassignedDuringPersonDeletionStaysOwnedByTheDeletedPerson() {
        RacingRepository repo = new RacingRepository();
        Clock clock = Clock.fixed(Instant.parse("2026-12-09T16:30:00Z"), ZoneOffset.UTC);
        TodoService deletion = new TodoService(repo, clock);
        TodoService otherPhone = new TodoService(repo, clock);
        deletion.create(ANNA, TodoContent.of("Anna 1"));
        long shared = deletion.create(PersonRef.SHARED, TodoContent.of("Shared, about to go to Anna")).id();

        // (builder, round 1: call adapted to the versioned API; the other phone sends the version it saw)
        repo.afterAnnaRead = () -> otherPhone.reassign(shared, repo.findById(shared).orElseThrow().version(), ANNA);
        deletion.onPersonDeleted(ANNA, PersonDeletionPolicy.MOVE_TO_SHARED);

        assertThat(repo.findAll()).as("items still owned by the deleted person")
                .noneMatch(i -> i.owner().equals(ANNA));
    }
}
