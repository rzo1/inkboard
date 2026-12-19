package dev.inkboard.todo.domain;

/** Outcome of {@link TodoService#onPersonDeleted}. */
public record PersonDeletionResult(PersonRef person, PersonDeletionPolicy policy, int moved, int deleted) {
}
