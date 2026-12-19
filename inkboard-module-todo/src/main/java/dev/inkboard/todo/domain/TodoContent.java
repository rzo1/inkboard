package dev.inkboard.todo.domain;

import dev.inkboard.spi.text.TextSanitizer;

/**
 * The user-editable fields of a todo (create and edit form). Validated and normalized on
 * construction through {@link TextSanitizer}: the title is one trimmed line with at least one visible
 * character (whitespace runs, including line breaks, become one space); notes are trimmed and
 * {@code null} when blank or invisible; control characters and unpaired surrogates are rejected.
 * Priority defaults to {@link Priority#NORMAL}.
 */
public record TodoContent(String title, String notes, DueDate due, Priority priority) {

    public static final int MAX_TITLE_LENGTH = 200;
    public static final int MAX_NOTES_LENGTH = 2000;

    public TodoContent {
        title = normalizeTitle(title);
        notes = normalizeNotes(notes);
        priority = priority == null ? Priority.NORMAL : priority;
    }

    public static TodoContent of(String title) {
        return new TodoContent(title, null, null, Priority.NORMAL);
    }

    public TodoContent withDue(DueDate newDue) {
        return new TodoContent(title, notes, newDue, priority);
    }

    public TodoContent withPriority(Priority newPriority) {
        return new TodoContent(title, notes, due, newPriority);
    }

    public TodoContent withNotes(String newNotes) {
        return new TodoContent(title, newNotes, due, priority);
    }

    static String normalizeTitle(String title) {
        return TextSanitizer.singleLine(title, "todo title", MAX_TITLE_LENGTH);
    }

    static String normalizeNotes(String notes) {
        return TextSanitizer.multiLineOptional(notes, "todo notes", MAX_NOTES_LENGTH);
    }
}
