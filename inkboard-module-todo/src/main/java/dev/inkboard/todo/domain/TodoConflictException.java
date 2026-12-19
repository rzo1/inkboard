package dev.inkboard.todo.domain;

import java.util.Optional;

/**
 * A concurrent change got in the way: the client's expected version is stale, an item was changed or
 * deleted between read and write (optimistic lock), or a move refers to an anchor that is no longer
 * in the same list. The transaction must be rolled back. REST: 409 with {@link #current()} in the
 * body, so the PWA can show "changed elsewhere" with the current state and let the user retry.
 */
public class TodoConflictException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient TodoItem current;

    public TodoConflictException(String message) {
        this(message, null);
    }

    /** @param current the item as it is stored now, or {@code null} if it no longer exists */
    public TodoConflictException(String message, TodoItem current) {
        super(message);
        this.current = current;
    }

    /** The stored item at the time of the conflict; empty if it was deleted or is not the subject. */
    public Optional<TodoItem> current() {
        return Optional.ofNullable(current);
    }
}
