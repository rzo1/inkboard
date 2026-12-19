package dev.inkboard.todo;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.ModuleIds;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * The TODO module: items per person or on the shared household list (title, notes, due date,
 * priority, done state, order), the admin API {@code /api/admin/todos}, the person deletion hook and
 * the widget {@code todo.list}.
 */
@ApplicationScoped
public class TodoModule implements InkboardModule {

    public static final String ID = "todo";

    /** Name of the module's JPA persistence unit ({@code META-INF/persistence.xml}). */
    public static final String PERSISTENCE_UNIT = "inkboard-todo";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String migrationLocation() {
        return ModuleIds.defaultMigrationLocation(ID);
    }
}
