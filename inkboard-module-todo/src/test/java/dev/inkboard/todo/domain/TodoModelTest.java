package dev.inkboard.todo.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;

class TodoModelTest {

    private static final Instant T = Instant.parse("2026-12-09T16:30:00Z");

    @Test
    void personRefIsAPersonIdOrShared() {
        assertThat(PersonRef.SHARED.isShared()).isTrue();
        assertThat(PersonRef.person(3).isShared()).isFalse();
        assertThat(PersonRef.person(3)).isEqualTo(PersonRef.ofNullable(3L));
        assertThat(PersonRef.ofNullable(null)).isSameAs(PersonRef.SHARED);
        assertThat(PersonRef.person(3).id()).hasValue(3);
        assertThat(PersonRef.SHARED.id()).isEmpty();
        assertThatThrownBy(() -> PersonRef.person(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void personRefKeyRoundTrips() {
        assertThat(PersonRef.person(12).key()).isEqualTo("person:12");
        assertThat(PersonRef.SHARED.key()).isEqualTo("shared");
        assertThat(PersonRef.parse("person:12")).isEqualTo(PersonRef.person(12));
        assertThat(PersonRef.parse(" 12 ")).isEqualTo(PersonRef.person(12));
        assertThat(PersonRef.parse("SHARED")).isEqualTo(PersonRef.SHARED);
        assertThatThrownBy(() -> PersonRef.parse("person:x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PersonRef.parse("person:-1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PersonRef.parse(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sharedSortsAfterPersons() {
        assertThat(PersonRef.ORDER.compare(PersonRef.person(9), PersonRef.SHARED)).isNegative();
        assertThat(PersonRef.ORDER.compare(PersonRef.person(1), PersonRef.person(2))).isNegative();
    }

    @Test
    void contentIsNormalizedAndValidated() {
        TodoContent c = new TodoContent("  Müll\n rausbringen ", "  ", null, null);
        assertThat(c.title()).isEqualTo("Müll rausbringen");
        assertThat(c.notes()).isNull();
        assertThat(c.priority()).isEqualTo(Priority.NORMAL);
        assertThat(TodoContent.of("x").withNotes(" a\nb ").notes()).isEqualTo("a\nb");

        assertThatThrownBy(() -> TodoContent.of(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TodoContent.of(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TodoContent.of("x".repeat(201))).isInstanceOf(IllegalArgumentException.class);
        assertThat(TodoContent.of("ü".repeat(200)).title()).hasSize(200);
        assertThatThrownBy(() -> TodoContent.of("x").withNotes("n".repeat(2001)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void doneAtIsSetExactlyWhenDone() {
        TodoItem open = TodoItem.create(PersonRef.SHARED, TodoContent.of("x"), 1024, T);
        assertThat(open.done()).isFalse();
        assertThat(open.doneAt()).isNull();
        TodoItem done = open.checkedOff(T);
        assertThat(done.done()).isTrue();
        assertThat(done.doneAt()).isEqualTo(T);
        assertThat(done.reopened().doneAt()).isNull();

        assertThatThrownBy(() -> new TodoItem(1L, PersonRef.SHARED, TodoContent.of("x"), true, null, 1, T, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TodoItem(1L, PersonRef.SHARED, TodoContent.of("x"), false, T, 1, T, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dueDateHasMinutePrecision() {
        DueDate d = DueDate.at(LocalDate.of(2026, 12, 9), LocalTime.of(18, 0, 42, 5));
        assertThat(d.time()).isEqualTo(LocalTime.of(18, 0));
        assertThat(d.isAllDay()).isFalse();
        assertThat(DueDate.on(LocalDate.of(2026, 12, 9)).isAllDay()).isTrue();
    }

    @Test
    void moveNeedsAnAnchorExactlyForBeforeAndAfter() {
        assertThatThrownBy(() -> new TodoMove(TodoMove.Kind.AFTER, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TodoMove(TodoMove.Kind.TOP, 3L)).isInstanceOf(IllegalArgumentException.class);
        assertThat(TodoMove.after(3).anchorId()).isEqualTo(3L);
    }

    @Test
    void defaultPersonDeletionPolicyMovesToShared() {
        assertThat(PersonDeletionPolicy.DEFAULT).isEqualTo(PersonDeletionPolicy.MOVE_TO_SHARED);
    }
}
