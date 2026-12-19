package dev.inkboard.todo.widget;

import java.time.Instant;
import java.time.ZoneId;

/**
 * Where the todo widget gets its rows: the database in production ({@code TodoFacade}), the fixed
 * demo data in the screenshot gallery and in render tests.
 */
@FunctionalInterface
public interface TodoWidgetSource {

    /**
     * @param now  render time
     * @param zone target zone ("today" and "overdue" are computed there)
     */
    TodoWidgetView view(TodoWidgetConfig config, Instant now, ZoneId zone);
}
