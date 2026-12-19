package dev.inkboard.todo.widget;

import dev.inkboard.todo.domain.DueDate;
import dev.inkboard.todo.domain.DueStatus;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.Priority;
import java.time.Instant;
import java.util.List;

/**
 * What the todo widget draws. Pure data; the Java2D renderer lays it out, resolves {@link Row#person()}
 * to a marker through the SPI person lookup (M2) and formats the due date in the target's locale.
 *
 * @param rows     open items first (sorted: overdue, high priority, due date, position), then recently
 *                 done items (most recent first)
 * @param moreOpen open items that did not fit ({@code "+3"} hint); 0 if all open items are shown
 */
public record TodoWidgetView(List<Row> rows, int moreOpen) {

    public TodoWidgetView {
        rows = List.copyOf(rows);
    }

    public boolean isEmpty() {
        return rows.isEmpty();
    }

    /**
     * @param person        owner for the marker; {@link PersonRef#SHARED} = household (no person marker)
     * @param dueStatus     computed in the target zone at render time
     * @param highlighted   open and overdue: draw emphasised (inverted / bold)
     * @param struckThrough done: draw struck through
     */
    public record Row(
            long id,
            PersonRef person,
            String title,
            Priority priority,
            DueDate due,
            DueStatus dueStatus,
            boolean highlighted,
            boolean struckThrough,
            Instant doneAt) {

        public boolean highPriority() {
            return priority == Priority.HIGH;
        }
    }
}
