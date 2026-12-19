package dev.inkboard.todo.domain;

/** No todo with this id. REST: 404. */
public class TodoNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public TodoNotFoundException(long id) {
        super("todo " + id + " not found");
    }
}
