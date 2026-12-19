package dev.inkboard.todo.demo;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.todo.domain.DueStatus;
import dev.inkboard.todo.domain.InMemoryTodoRepository;
import dev.inkboard.todo.domain.PersonDeletionPolicy;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.domain.TodoService;
import dev.inkboard.todo.widget.DoneDisplay;
import dev.inkboard.todo.widget.TodoWidgetConfig;
import dev.inkboard.todo.widget.TodoWidgetView;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TodoDemoDataTest {

    private static TodoService service() {
        return new TodoService(new InMemoryTodoRepository().with(TodoDemoData.items()), TodoDemoData.CLOCK);
    }

    @Test
    void itemsAreConsistent() {
        List<TodoItem> items = TodoDemoData.items();
        assertThat(items).extracting(TodoItem::id).doesNotHaveDuplicates();
        assertThat(items).extracting(TodoItem::owner).contains(TodoDemoData.ANNA, TodoDemoData.BEN, PersonRef.SHARED);
        assertThat(items).allMatch(i -> !i.createdAt().isAfter(TodoDemoData.NOW));
        assertThat(items).filteredOn(TodoItem::done).allMatch(i -> !i.doneAt().isAfter(TodoDemoData.NOW));
        assertThat(items).anyMatch(i -> i.title().contains("ä") || i.title().contains("ü") || i.title().contains("ö"));
        assertThat(TodoDemoData.PERSONS).hasSize(2);
        // every due category is represented
        assertThat(items).filteredOn(i -> !i.done())
                .extracting(i -> DueStatus.of(i.due(), TodoDemoData.NOW, TodoDemoData.ZONE))
                .contains(DueStatus.OVERDUE, DueStatus.DUE_TODAY, DueStatus.UPCOMING, DueStatus.LATER, DueStatus.NONE);
    }

    @Test
    void widgetForBothPersonsShowsOverdueFirstAndRecentlyDoneStruckThrough() {
        TodoWidgetConfig config = TodoWidgetConfig.DEFAULT
                .withPersons(Set.of(TodoDemoData.ANNA, TodoDemoData.BEN))
                .withMaxItems(12)
                .withDoneDisplay(DoneDisplay.SHOW_RECENT);

        TodoWidgetView view = service().widget(config, TodoDemoData.NOW, TodoDemoData.ZONE);

        assertThat(view.rows()).extracting(TodoWidgetView.Row::person).containsOnly(TodoDemoData.ANNA, TodoDemoData.BEN);
        assertThat(view.rows().subList(0, 2)).allMatch(TodoWidgetView.Row::highlighted)
                .extracting(TodoWidgetView.Row::title)
                .containsExactly("Zahnarzttermin für Ben vereinbaren", "Fahrradschloss reparieren");
        assertThat(view.rows()).filteredOn(TodoWidgetView.Row::struckThrough).extracting(TodoWidgetView.Row::title)
                .containsExactly("Altglas wegbringen", "Müll rausbringen");
        assertThat(view.rows()).extracting(TodoWidgetView.Row::title).doesNotContain("Fenster putzen");
    }

    @Test
    void demoServiceSupportsTheGalleryScenarios() {
        TodoService service = service();
        TodoItem created = service.create(TodoDemoData.BEN, TodoContent.of("Neue Aufgabe"));
        assertThat(created.id()).isGreaterThan((long) TodoDemoData.items().size());

        service.onPersonDeleted(TodoDemoData.BEN, PersonDeletionPolicy.DEFAULT);
        assertThat(service.list(TodoDemoData.BEN)).isEmpty();
        assertThat(service.list(PersonRef.SHARED)).extracting(TodoItem::title).contains("Fahrradschloss reparieren", "Neue Aufgabe");
    }
}
