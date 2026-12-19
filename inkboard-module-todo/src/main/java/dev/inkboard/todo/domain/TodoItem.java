package dev.inkboard.todo.domain;

import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;

/**
 * A todo item.
 *
 * @param id        database id, {@code null} until inserted
 * @param owner     person or {@link PersonRef#SHARED}
 * @param content   title, notes, due date, priority
 * @param done      checked off
 * @param doneAt    when it was checked off; set if and only if {@code done}
 * @param position  sort key within the owner's list (gap-based, see {@link TodoOrdering}); never sent
 *                  by clients
 * @param createdAt creation time
 * @param version   the <em>content version</em> clients see and send back as {@code expectedVersion}:
 *                  incremented by the service on every content change (edit, check off, uncheck,
 *                  reassign), but not by moves or renumbering, so a reorder never invalidates what
 *                  another phone loaded. A plain column in JPA.
 * @param rowVersion optimistic-lock version of the row, incremented by the repository on every write
 *                  including position changes ({@code @Version} in JPA). Internal: never sent to clients.
 */
public record TodoItem(
        Long id,
        PersonRef owner,
        TodoContent content,
        boolean done,
        Instant doneAt,
        long position,
        Instant createdAt,
        long version,
        long rowVersion) {

    /** Order within one owner's list: position, then id (a total order even if positions collide). */
    public static final Comparator<TodoItem> LIST_ORDER = Comparator.comparingLong(TodoItem::position)
            .thenComparing(TodoItem::id, Comparator.nullsLast(Comparator.naturalOrder()));

    public TodoItem {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(createdAt, "createdAt");
        if (done != (doneAt != null)) {
            throw new IllegalArgumentException("doneAt must be set exactly when the item is done");
        }
    }

    /** A new, open item that is not stored yet. */
    public static TodoItem create(PersonRef owner, TodoContent content, long position, Instant createdAt) {
        return new TodoItem(null, owner, content, false, null, position, createdAt, 0, 0);
    }

    public String title() {
        return content.title();
    }

    public String notes() {
        return content.notes();
    }

    public DueDate due() {
        return content.due();
    }

    public Priority priority() {
        return content.priority();
    }

    public TodoItem withId(long newId) {
        return new TodoItem(newId, owner, content, done, doneAt, position, createdAt, version, rowVersion);
    }

    /** Used by repositories: the stored row version after a write. */
    public TodoItem withRowVersion(long newRowVersion) {
        return new TodoItem(id, owner, content, done, doneAt, position, createdAt, version, newRowVersion);
    }

    /** The same item with the content version incremented (the service calls it for content changes). */
    public TodoItem nextContentVersion() {
        return new TodoItem(id, owner, content, done, doneAt, position, createdAt, version + 1, rowVersion);
    }

    public TodoItem withContent(TodoContent newContent) {
        return new TodoItem(id, owner, newContent, done, doneAt, position, createdAt, version, rowVersion);
    }

    public TodoItem withPosition(long newPosition) {
        return new TodoItem(id, owner, content, done, doneAt, newPosition, createdAt, version, rowVersion);
    }

    public TodoItem withOwner(PersonRef newOwner, long newPosition) {
        return new TodoItem(id, newOwner, content, done, doneAt, newPosition, createdAt, version, rowVersion);
    }

    public TodoItem checkedOff(Instant at) {
        return new TodoItem(id, owner, content, true, Objects.requireNonNull(at, "at"), position, createdAt, version, rowVersion);
    }

    public TodoItem reopened() {
        return new TodoItem(id, owner, content, false, null, position, createdAt, version, rowVersion);
    }
}
