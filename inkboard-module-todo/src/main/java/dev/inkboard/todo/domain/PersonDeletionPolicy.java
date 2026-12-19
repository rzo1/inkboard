package dev.inkboard.todo.domain;

/**
 * What happens to a person's todos when the person is deleted (rule: deleting a person must not
 * break modules; their items become shared or are removed explicitly).
 */
public enum PersonDeletionPolicy {
    /** Default: the items are appended to the shared household list, keeping their order and state. */
    MOVE_TO_SHARED,
    /** The items are deleted. Only on an explicit choice. */
    DELETE_ITEMS;

    public static final PersonDeletionPolicy DEFAULT = MOVE_TO_SHARED;
}
