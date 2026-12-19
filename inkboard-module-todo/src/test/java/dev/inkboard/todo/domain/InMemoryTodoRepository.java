package dev.inkboard.todo.domain;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Test fake with the same concurrency contract as the JPA implementation: {@link #update} is an
 * atomic compare-and-set on the row version and never resurrects a deleted item. There are no
 * transactions (no rollback) and no row locks, which is the harsher setting for the order invariants.
 */
public class InMemoryTodoRepository implements TodoRepository {

    private final Map<Long, TodoItem> store = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();
    public final AtomicInteger updates = new AtomicInteger();

    @Override
    public Optional<TodoItem> findById(long id) {
        return Optional.ofNullable(store.get(id));
    }

    @Override
    public List<TodoItem> findByOwnerForUpdate(PersonRef owner) {
        return store.values().stream().filter(i -> i.owner().equals(owner)).toList();
    }

    @Override
    public List<TodoItem> findByOwners(Collection<PersonRef> owners) {
        Set<PersonRef> set = Set.copyOf(owners);
        return store.values().stream().filter(i -> set.contains(i.owner())).toList();
    }

    @Override
    public List<TodoItem> findAll() {
        return List.copyOf(store.values());
    }

    @Override
    public TodoItem insert(TodoItem item) {
        if (item.id() != null) {
            throw new IllegalArgumentException("already has an id");
        }
        TodoItem stored = item.withId(ids.incrementAndGet()).withRowVersion(0);
        store.put(stored.id(), stored);
        return stored;
    }

    @Override
    public TodoItem update(TodoItem item) {
        TodoItem[] result = new TodoItem[1];
        store.compute(item.id(), (id, current) -> {
            if (current == null || current.rowVersion() != item.rowVersion()) {
                return current;
            }
            result[0] = item.withRowVersion(item.rowVersion() + 1);
            return result[0];
        });
        if (result[0] == null) {
            throw new TodoConflictException("todo " + item.id() + " changed or deleted meanwhile");
        }
        updates.incrementAndGet();
        return result[0];
    }

    @Override
    public boolean delete(long id, long expectedRowVersion) {
        boolean[] removed = new boolean[1];
        boolean[] conflict = new boolean[1];
        store.computeIfPresent(id, (key, current) -> {
            if (current.rowVersion() != expectedRowVersion) {
                conflict[0] = true;
                return current;
            }
            removed[0] = true;
            return null;
        });
        if (conflict[0]) {
            throw new TodoConflictException("todo " + id + " changed meanwhile");
        }
        return removed[0];
    }

    /** Puts items with fixed ids (demo data); later inserts get higher ids. */
    public InMemoryTodoRepository with(List<TodoItem> items) {
        for (TodoItem i : items) {
            store.put(i.id(), i);
            ids.accumulateAndGet(i.id(), Math::max);
        }
        return this;
    }
}
