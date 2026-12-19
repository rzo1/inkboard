package dev.inkboard.todo.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.todo.domain.InMemoryTodoRepository;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.Priority;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.domain.TodoService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M4/M6 pre-work round 2 (MINOR, therefore opt-in:
 * {@code mvn verify -Dinkboard.adversary.minor=true}).
 *
 * <p>{@link TodoService#delete(long, long)} compares the expected version in a read and then calls
 * {@code TodoRepository.delete(long id)}, which takes no version. Every other write goes through the
 * compare-and-set {@code update}, and the service javadoc claims that this "also catches races between
 * this method's read and its write". For delete it does not: an edit committed between the version check
 * and the delete is destroyed with the item, and the repository contract does not require JPA's version
 * check on remove (a JPQL bulk {@code DELETE ... WHERE id = :id} in M6 would satisfy the interface as
 * written).
 *
 * <p>Expected: the repository delete is a compare-and-set as well ({@code delete(id, expectedVersion)},
 * or the contract requires {@code em.remove} of the managed, version-checked entity), so the racing
 * edit leads to a conflict instead of silently disappearing.
 */
class DeleteVersionRaceTest {

    /** Runs a "concurrent, committed" edit right before the delete hits the store. */
    static final class RacingRepository extends InMemoryTodoRepository {
        volatile Runnable beforeDelete;

        // (builder, round 2: signature adapted to the compare-and-set delete this finding asked for)
        @Override
        public boolean delete(long id, long expectedRowVersion) {
            Runnable hook = beforeDelete;
            if (hook != null) {
                beforeDelete = null;
                hook.run();
            }
            return super.delete(id, expectedRowVersion);
        }
    }

    @Test
    void editCommittedBetweenVersionCheckAndDeleteIsLostSilently() {
        RacingRepository repo = new RacingRepository();
        TodoService service = new TodoService(repo,
                Clock.fixed(Instant.parse("2026-12-09T16:30:00Z"), ZoneOffset.UTC));
        TodoItem item = service.create(PersonRef.person(1), TodoContent.of("Zahnarzt anrufen"));

        repo.beforeDelete = () -> service.edit(item.id(), item.version(),
                item.content().withPriority(Priority.HIGH).withNotes("Termin vor Weihnachten!"));
        Throwable thrown = catchThrowable(() -> service.delete(item.id(), item.version()));

        assertThat(thrown != null || repo.findById(item.id()).isPresent())
                .as("the concurrent edit was either kept or reported as a conflict (thrown: %s, stored: %s)",
                        thrown, repo.findById(item.id()))
                .isTrue();
    }
}
