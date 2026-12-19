package dev.inkboard.todo.widget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.todo.domain.DueDate;
import dev.inkboard.todo.domain.DueStatus;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.Priority;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TodoWidgetModelTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 9);
    private static final Instant NOW = ZonedDateTime.of(TODAY, LocalTime.of(17, 30), BERLIN).toInstant();
    private static final PersonRef ANNA = PersonRef.person(1);
    private static final PersonRef BEN = PersonRef.person(2);
    private static final PersonRef CARL = PersonRef.person(3);

    private final List<TodoItem> items = new ArrayList<>();

    private TodoItem add(PersonRef owner, String title, DueDate due, Priority priority) {
        long id = items.size() + 1L;
        TodoItem item = new TodoItem(id, owner, new TodoContent(title, null, due, priority), false, null,
                id * 1024, NOW.minus(Duration.ofDays(3)), 0, 0);
        items.add(item);
        return item;
    }

    private void addDone(PersonRef owner, String title, Instant doneAt) {
        long id = items.size() + 1L;
        items.add(new TodoItem(id, owner, TodoContent.of(title), true, doneAt, id * 1024, NOW.minus(Duration.ofDays(5)), 0, 0));
    }

    private TodoWidgetView build(TodoWidgetConfig config) {
        return TodoWidgetModel.build(items, config, NOW, BERLIN);
    }

    private static List<String> titles(TodoWidgetView view) {
        return view.rows().stream().map(TodoWidgetView.Row::title).toList();
    }

    @Test
    void showsOnlyTheSelectedPersonsOpenTodosWithOverdueHighlighted() {
        add(ANNA, "Anna overdue", DueDate.on(TODAY.minusDays(1)), Priority.NORMAL);
        add(ANNA, "Anna today", DueDate.on(TODAY), Priority.NORMAL);
        add(BEN, "Ben overdue", DueDate.at(TODAY, LocalTime.of(12, 0)), Priority.NORMAL);
        add(BEN, "Ben open", null, Priority.NORMAL);
        add(CARL, "Carl overdue", DueDate.on(TODAY.minusDays(3)), Priority.HIGH);
        add(PersonRef.SHARED, "Shared", null, Priority.NORMAL);
        addDone(ANNA, "Anna done", NOW.minusSeconds(60));

        TodoWidgetView view = build(TodoWidgetConfig.DEFAULT.withPersons(Set.of(ANNA, BEN)));

        assertThat(view.rows()).extracting(TodoWidgetView.Row::person).containsOnly(ANNA, BEN);
        assertThat(titles(view)).containsExactlyInAnyOrder("Anna overdue", "Anna today", "Ben overdue", "Ben open");
        assertThat(view.rows()).filteredOn(TodoWidgetView.Row::highlighted).extracting(TodoWidgetView.Row::title)
                .containsExactly("Anna overdue", "Ben overdue");
        assertThat(view.rows()).noneMatch(TodoWidgetView.Row::struckThrough);
        assertThat(view.rows()).filteredOn(r -> r.title().equals("Anna today"))
                .singleElement().extracting(TodoWidgetView.Row::dueStatus).isEqualTo(DueStatus.DUE_TODAY);
    }

    @Test
    void emptySelectionShowsEverybodyAndSharedCanBeSelected() {
        add(ANNA, "A", null, Priority.NORMAL);
        add(PersonRef.SHARED, "S", null, Priority.NORMAL);
        add(CARL, "C", null, Priority.NORMAL);

        assertThat(titles(build(TodoWidgetConfig.DEFAULT))).containsExactlyInAnyOrder("A", "S", "C");
        assertThat(titles(build(TodoWidgetConfig.DEFAULT.withPersons(Set.of(PersonRef.SHARED))))).containsExactly("S");
        // a deleted person's id simply matches nothing
        assertThat(build(TodoWidgetConfig.DEFAULT.withPersons(Set.of(PersonRef.person(99)))).isEmpty()).isTrue();
    }

    @Test
    void sortsOverdueThenHighPriorityThenDueDateThenPosition() {
        add(ANNA, "no due, normal, pos 1", null, Priority.NORMAL);
        add(ANNA, "due in 3 days", DueDate.on(TODAY.plusDays(3)), Priority.NORMAL);
        add(ANNA, "high, no due", null, Priority.HIGH);
        add(ANNA, "overdue normal", DueDate.on(TODAY.minusDays(2)), Priority.NORMAL);
        add(ANNA, "due today 19:00", DueDate.at(TODAY, LocalTime.of(19, 0)), Priority.NORMAL);
        add(ANNA, "high, due tomorrow", DueDate.on(TODAY.plusDays(1)), Priority.HIGH);
        add(ANNA, "overdue high", DueDate.on(TODAY.minusDays(1)), Priority.HIGH);
        add(ANNA, "due today all day", DueDate.on(TODAY), Priority.NORMAL);
        add(ANNA, "no due, normal, pos 9", null, Priority.NORMAL);

        assertThat(titles(build(TodoWidgetConfig.DEFAULT.withMaxItems(20)))).containsExactly(
                "overdue high",
                "overdue normal",
                "high, due tomorrow",
                "high, no due",
                "due today 19:00",
                "due today all day",
                "due in 3 days",
                "no due, normal, pos 1",
                "no due, normal, pos 9");
    }

    @Test
    void maxItemsCutsAndReportsTheRest() {
        for (int i = 0; i < 5; i++) {
            add(ANNA, "open " + i, null, Priority.NORMAL);
        }
        TodoWidgetView view = build(TodoWidgetConfig.DEFAULT.withMaxItems(3));
        assertThat(titles(view)).containsExactly("open 0", "open 1", "open 2");
        assertThat(view.moreOpen()).isEqualTo(2);
        assertThat(build(TodoWidgetConfig.DEFAULT).moreOpen()).isZero();
    }

    @Test
    void doneItemsAreHiddenOrShownStruckThroughWithinTheRecentWindow() {
        add(ANNA, "open", null, Priority.NORMAL);
        addDone(ANNA, "done 1h ago", NOW.minus(Duration.ofHours(1)));
        addDone(ANNA, "done 5h ago", NOW.minus(Duration.ofHours(5)));
        addDone(ANNA, "done 30h ago", NOW.minus(Duration.ofHours(30)));
        // done and overdue: never highlighted
        items.add(new TodoItem(99L, ANNA, TodoContent.of("done overdue").withDue(DueDate.on(TODAY.minusDays(4))), true,
                NOW.minus(Duration.ofHours(2)), 99 * 1024, NOW.minus(Duration.ofDays(9)), 0, 0));

        assertThat(titles(build(TodoWidgetConfig.DEFAULT))).containsExactly("open");

        TodoWidgetView recent = build(TodoWidgetConfig.DEFAULT.withDoneDisplay(DoneDisplay.SHOW_RECENT).withRecentDoneHours(24));
        assertThat(titles(recent)).containsExactly("open", "done 1h ago", "done overdue", "done 5h ago");
        assertThat(recent.rows().subList(1, 4)).allMatch(TodoWidgetView.Row::struckThrough)
                .noneMatch(TodoWidgetView.Row::highlighted);
        assertThat(recent.rows().get(1).doneAt()).isEqualTo(NOW.minus(Duration.ofHours(1)));

        TodoWidgetView narrow = build(TodoWidgetConfig.DEFAULT.withDoneDisplay(DoneDisplay.SHOW_RECENT).withRecentDoneHours(4));
        assertThat(titles(narrow)).containsExactly("open", "done 1h ago", "done overdue");
    }

    @Test
    void openItemsHavePriorityOverDoneItemsForTheMaxItems() {
        add(ANNA, "open 1", null, Priority.NORMAL);
        add(ANNA, "open 2", null, Priority.NORMAL);
        addDone(ANNA, "done", NOW.minusSeconds(10));

        TodoWidgetView view = build(TodoWidgetConfig.DEFAULT.withMaxItems(2).withDoneDisplay(DoneDisplay.SHOW_RECENT));
        assertThat(titles(view)).containsExactly("open 1", "open 2");
        assertThat(view.moreOpen()).isZero();
    }

    @Test
    void overdueFollowsTheTargetZoneAcrossDst() {
        // all-day due on the 25-hour fall-back day: still due at 23:30 local time, overdue at midnight
        LocalDate fallBack = LocalDate.of(2026, 10, 25);
        add(ANNA, "x", DueDate.on(fallBack), Priority.NORMAL);
        Instant lateEvening = ZonedDateTime.of(fallBack, LocalTime.of(23, 30), BERLIN).toInstant();

        assertThat(TodoWidgetModel.build(items, TodoWidgetConfig.DEFAULT, lateEvening, BERLIN).rows().getFirst().highlighted())
                .isFalse();
        assertThat(TodoWidgetModel.build(items, TodoWidgetConfig.DEFAULT, lateEvening.plusSeconds(1800), BERLIN)
                .rows().getFirst().highlighted()).isTrue();
    }

    @Test
    void configValidation() {
        assertThatThrownBy(() -> TodoWidgetConfig.DEFAULT.withMaxItems(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TodoWidgetConfig.DEFAULT.withRecentDoneHours(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TodoWidgetConfig.DEFAULT.withUpcomingDays(-1)).isInstanceOf(IllegalArgumentException.class);
        TodoWidgetConfig c = new TodoWidgetConfig(null, 5, null, 24, 7);
        assertThat(c.persons()).isEmpty();
        assertThat(c.doneDisplay()).isEqualTo(DoneDisplay.HIDE);
        assertThat(c.allPersons()).isTrue();
    }
}
