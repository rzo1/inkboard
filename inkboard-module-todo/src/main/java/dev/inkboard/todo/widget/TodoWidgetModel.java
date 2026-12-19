package dev.inkboard.todo.widget;

import dev.inkboard.todo.domain.DueStatus;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.Priority;
import dev.inkboard.todo.domain.TodoItem;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Pure function from todo items and widget config to the widget's rows. */
public final class TodoWidgetModel {

    private TodoWidgetModel() {
    }

    private record Ranked(TodoItem item, DueStatus status, Instant deadline) {
        boolean overdue() {
            return status == DueStatus.OVERDUE;
        }
    }

    /** Overdue first, then high priority, then earliest deadline (none last), then list position. */
    private static final Comparator<Ranked> OPEN_ORDER = Comparator
            .comparing((Ranked r) -> !r.overdue())
            .thenComparing(r -> r.item().priority() != Priority.HIGH)
            .thenComparing(Ranked::deadline, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparingLong(r -> r.item().position())
            .thenComparing(r -> r.item().owner(), PersonRef.ORDER)
            .thenComparing(r -> r.item().id(), Comparator.nullsLast(Comparator.naturalOrder()));

    private static final Comparator<Ranked> DONE_ORDER = Comparator
            .comparing((Ranked r) -> r.item().doneAt(), Comparator.reverseOrder())
            .thenComparing(r -> r.item().id(), Comparator.nullsLast(Comparator.naturalOrder()));

    /**
     * @param items any items; those of other persons are filtered out here
     * @param now   render time
     * @param zone  target zone (for "today" and all-day deadlines)
     */
    public static TodoWidgetView build(Collection<TodoItem> items, TodoWidgetConfig config, Instant now, ZoneId zone) {
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(zone, "zone");
        Instant doneSince = now.minus(Duration.ofHours(config.recentDoneHours()));
        List<Ranked> open = new ArrayList<>();
        List<Ranked> done = new ArrayList<>();
        for (TodoItem item : items) {
            if (!config.includes(item.owner())) {
                continue;
            }
            Ranked ranked = new Ranked(item, DueStatus.of(item.due(), now, zone, config.upcomingDays()),
                    item.due() == null ? null : item.due().deadline(zone));
            if (!item.done()) {
                open.add(ranked);
            } else if (config.doneDisplay() == DoneDisplay.SHOW_RECENT && !item.doneAt().isBefore(doneSince)) {
                done.add(ranked);
            }
        }
        open.sort(OPEN_ORDER);
        done.sort(DONE_ORDER);

        List<TodoWidgetView.Row> rows = new ArrayList<>(config.maxItems());
        for (Ranked r : open) {
            if (rows.size() == config.maxItems()) {
                break;
            }
            rows.add(row(r, r.overdue(), false));
        }
        int moreOpen = open.size() - rows.size();
        for (Ranked r : done) {
            if (rows.size() == config.maxItems()) {
                break;
            }
            rows.add(row(r, false, true));
        }
        return new TodoWidgetView(rows, moreOpen);
    }

    private static TodoWidgetView.Row row(Ranked r, boolean highlighted, boolean struck) {
        TodoItem i = r.item();
        return new TodoWidgetView.Row(i.id() == null ? 0 : i.id(), i.owner(), i.title(), i.priority(), i.due(),
                r.status(), highlighted, struck, i.doneAt());
    }
}
