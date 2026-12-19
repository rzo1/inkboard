package dev.inkboard.todo.domain;

import java.util.Objects;

/**
 * Where to move an item within its owner's list. Moves are relative to an anchor item (or the list
 * ends), never absolute indexes or positions, so a client with a slightly stale view still produces
 * the intended order, and a move against an anchor that was deleted or moved to another list in the
 * meantime is rejected ({@link TodoConflictException}) instead of landing somewhere random.
 */
public record TodoMove(Kind kind, Long anchorId) {

    public enum Kind { TOP, BOTTOM, BEFORE, AFTER }

    public TodoMove {
        Objects.requireNonNull(kind, "kind");
        boolean needsAnchor = kind == Kind.BEFORE || kind == Kind.AFTER;
        if (needsAnchor != (anchorId != null)) {
            throw new IllegalArgumentException(kind + (needsAnchor ? " needs" : " takes no") + " anchor id");
        }
    }

    public static TodoMove top() {
        return new TodoMove(Kind.TOP, null);
    }

    public static TodoMove bottom() {
        return new TodoMove(Kind.BOTTOM, null);
    }

    public static TodoMove before(long anchorId) {
        return new TodoMove(Kind.BEFORE, anchorId);
    }

    public static TodoMove after(long anchorId) {
        return new TodoMove(Kind.AFTER, anchorId);
    }
}
