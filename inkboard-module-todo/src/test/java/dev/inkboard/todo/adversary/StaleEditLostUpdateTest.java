package dev.inkboard.todo.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.todo.domain.DueDate;
import dev.inkboard.todo.domain.InMemoryTodoRepository;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.Priority;
import dev.inkboard.todo.domain.TodoConflictException;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.domain.TodoService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M4/M6 pre-work round 1 (MAJOR).
 *
 * <p>{@link TodoService#edit} replaces the whole content (title, notes, due, priority) but takes no
 * expected version: the compare-and-set only covers the few microseconds between its own
 * {@code get} and {@code update}, which run in one transaction anyway. A user-level lost update is
 * therefore silent: phone A opens the edit form, phone B sets a due date and high priority, phone A
 * saves its (stale) form with a corrected title, and B's change is gone without a 409. The REST layer
 * cannot add {@code If-Match} on top because the service offers no way to pass the version the
 * client saw. The builder's stress test only checks the narrow in-call race, not this one.
 *
 * <p>Expected: {@code edit} (and the other mutating calls a client issues from a possibly stale view)
 * accepts the version the client saw and throws {@link TodoConflictException} on mismatch, or edits
 * become field-level patches. Either way B's due date must not vanish silently.
 */
class StaleEditLostUpdateTest {

    private static final PersonRef ANNA = PersonRef.person(1);

    @Test
    void staleFullFormSaveSilentlyDropsAConcurrentEdit() {
        TodoService service = new TodoService(new InMemoryTodoRepository(),
                Clock.fixed(Instant.parse("2026-12-09T16:30:00Z"), ZoneOffset.UTC));
        long id = service.create(ANNA, TodoContent.of("Milch")).id();

        // phone A loads the item into its edit form
        TodoItem formOnPhoneA = service.get(id);

        // phone B sets a due date and high priority
        LocalDate friday = LocalDate.of(2026, 12, 11);
        // (builder, round 1: calls adapted to the versioned API the fix introduced; each phone sends the
        // version it loaded, here both loaded the same state; the assertion is unchanged)
        service.edit(id, formOnPhoneA.version(),
                formOnPhoneA.content().withDue(DueDate.on(friday)).withPriority(Priority.HIGH));

        // phone A saves its form: only the title was changed there, the rest is A's stale state
        TodoContent staleForm = new TodoContent("Milch 2 l", formOnPhoneA.notes(), formOnPhoneA.due(),
                formOnPhoneA.priority());
        Throwable thrown = catchThrowable(() -> service.edit(id, formOnPhoneA.version(), staleForm));

        TodoItem stored = service.get(id);
        assertThat(thrown instanceof TodoConflictException
                        || (DueDate.on(friday).equals(stored.due()) && stored.priority() == Priority.HIGH))
                .as("stale save must either be rejected with a conflict or keep B's due date/priority; "
                        + "got thrown=%s, stored=%s", thrown, stored.content())
                .isTrue();
    }
}
