package dev.inkboard.todo.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.todo.domain.InMemoryTodoRepository;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.domain.TodoMove;
import dev.inkboard.todo.domain.TodoService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M4/M6 pre-work round 2 (MINOR, therefore opt-in:
 * {@code mvn verify -Dinkboard.adversary.minor=true}).
 *
 * <p>The round-1 fix makes every client mutation carry {@code expectedVersion}, and every write bumps
 * the version, "also a pure reorder". Moves to the top always take the midpoint between 0 and the first
 * position, so after about ten "move to top" actions on one phone the list is renumbered and
 * <b>every</b> item gets a new version. Another phone that loaded the list before then gets a 409 when
 * it simply checks off an item nobody touched ("Brot"): a position change is reported as a content
 * conflict. The design only accepts this for "a form opened before a reorder"; the real impact is on
 * the most frequent action of a todo app, and on a long shared household list it hits everyone.
 *
 * <p>Expected: a reorder (or renumber) does not invalidate the version that check-off/edit/delete
 * compare against, e.g. a separate content version (or {@code @Version} excluded from position
 * updates), or check-off/uncheck/edit/delete ignore version differences that come only from position
 * changes.
 */
class ReorderSpuriousConflictTest {

    private static final PersonRef SHARED = PersonRef.SHARED;

    @Test
    void checkOffOfAnUntouchedItemFailsAfterAnotherPhoneReordered() {
        TodoService service = new TodoService(new InMemoryTodoRepository(),
                Clock.fixed(Instant.parse("2026-12-09T16:30:00Z"), ZoneOffset.UTC));
        TodoItem brot = service.create(SHARED, TodoContent.of("Brot"));
        for (int i = 1; i <= 15; i++) {
            service.create(SHARED, TodoContent.of("Item " + i));
        }

        // phone B loads the shared list
        List<TodoItem> phoneB = service.list(SHARED);
        TodoItem brotOnB = phoneB.stream().filter(i -> i.id().equals(brot.id())).findFirst().orElseThrow();

        // phone A drags the last twelve items to the top, one after another (e.g. "urgent first")
        for (TodoItem item : phoneB.subList(phoneB.size() - 12, phoneB.size())) {
            TodoItem current = service.get(item.id());
            service.move(current.id(), current.version(), TodoMove.top());
        }
        TodoItem brotNow = service.get(brot.id());
        assertThat(brotNow.content()).as("Brot's content was not touched").isEqualTo(brotOnB.content());
        assertThat(brotNow.done()).isFalse();

        // phone B checks off "Brot" with the version it loaded
        Throwable thrown = catchThrowable(() -> service.checkOff(brot.id(), brotOnB.version()));

        assertThat(thrown).as("check-off of an item whose content nobody changed").isNull();
    }
}
