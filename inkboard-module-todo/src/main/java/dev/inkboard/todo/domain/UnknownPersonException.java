package dev.inkboard.todo.domain;

/**
 * The person an item is assigned to does not exist (any more) when the write reaches the database: the
 * foreign key {@code todo_item.person_id -> core_person} refused it (SQL state 23503), e.g. because the
 * person was deleted by a concurrent request. REST: 400 {@code unknown_person}.
 */
public class UnknownPersonException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    public UnknownPersonException() {
        super("personId: no such person");
    }
}
