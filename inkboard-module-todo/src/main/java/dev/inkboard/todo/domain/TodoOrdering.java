package dev.inkboard.todo.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

/**
 * Gap-based positions within one owner's list.
 *
 * <p>Items get positions {@code GAP, 2·GAP, 3·GAP, ...}. Appending takes {@code last + GAP}; moving
 * between two neighbours takes the midpoint, so a move writes one row. When two neighbours are
 * adjacent (no integer left between them), a small window around the spot is respaced
 * ({@link #respace}), growing only as far as needed; with {@code GAP = 1024} that happens after about
 * ten moves into the same spot. Appends near {@code Long.MAX_VALUE} renumber the whole list. Positions
 * are always positive; anything else (e.g. from a hand-edited database) is respaced away.
 *
 * <p>The list order is {@link TodoItem#LIST_ORDER} (position, then id), which is total even if two
 * items share a position, so a collision can never make the order undefined; the next move into
 * that spot renumbers it away.
 */
public final class TodoOrdering {

    public static final long GAP = 1024;

    private TodoOrdering() {
    }

    /**
     * Position for an item inserted at {@code index} of {@code sortedOthers} (the list without the
     * item, in {@link TodoItem#LIST_ORDER}), or empty if there is no free integer there and the list
     * has to be {@link #renumber renumbered}.
     */
    public static OptionalLong positionAt(List<TodoItem> sortedOthers, int index) {
        if (index < 0 || index > sortedOthers.size()) {
            throw new IndexOutOfBoundsException("index " + index + " for list of " + sortedOthers.size());
        }
        long lower = index == 0 ? 0 : sortedOthers.get(index - 1).position();
        if (lower < 0) {
            return OptionalLong.empty();
        }
        if (index == sortedOthers.size()) {
            return lower > Long.MAX_VALUE - GAP ? OptionalLong.empty() : OptionalLong.of(lower + GAP);
        }
        long upper = sortedOthers.get(index).position();
        if (upper - lower < 2) { // both are >= 0 here, so the subtraction cannot overflow
            return OptionalLong.empty();
        }
        return OptionalLong.of(lower + (upper - lower) / 2);
    }

    /**
     * Respaces a window around {@code index} so that the item placed there gets a position strictly
     * between its neighbours, touching as few rows as possible. The window starts as the item and one
     * neighbour on each side and doubles until the free range around it gives every item in it a step of
     * at least {@link #MIN_STEP} (at the end of the list the range is open). Only when the window covers
     * the whole list does this amount to a full {@link #renumber}.
     *
     * @param ordered the list in its new order, the moved item already at {@code index}
     * @return the same items in the same order with new positions (items outside the window unchanged)
     */
    public static List<TodoItem> respace(List<TodoItem> ordered, int index) {
        int n = ordered.size();
        if (index < 0 || index >= n) {
            throw new IndexOutOfBoundsException("index " + index + " for list of " + n);
        }
        for (int radius = 1; ; radius *= 2) {
            int from = Math.max(0, index - radius);
            int to = Math.min(n, index + radius + 1); // window = [from, to)
            if (from == 0 && to == n) {
                return renumber(ordered);
            }
            int count = to - from;
            long lower = from == 0 ? 0 : ordered.get(from - 1).position();
            if (lower < 0) {
                continue;
            }
            long step;
            if (to == n) {
                step = lower <= Long.MAX_VALUE - GAP * (count + 1L) ? GAP : 0;
            } else {
                long upper = ordered.get(to).position();
                step = upper > lower ? (upper - lower) / (count + 1) : 0;
            }
            if (step >= MIN_STEP) {
                List<TodoItem> result = new ArrayList<>(ordered);
                for (int k = 0; k < count; k++) {
                    result.set(from + k, ordered.get(from + k).withPosition(lower + step * (k + 1)));
                }
                return result;
            }
        }
    }

    /** Smallest step {@link #respace} accepts, so the respaced window has room for later moves. */
    public static final long MIN_STEP = 16;

    /** The same items in the same order with positions {@code GAP, 2·GAP, ...}. */
    public static List<TodoItem> renumber(List<TodoItem> ordered) {
        List<TodoItem> result = new ArrayList<>(ordered.size());
        for (int i = 0; i < ordered.size(); i++) {
            result.add(ordered.get(i).withPosition((i + 1) * GAP));
        }
        return result;
    }
}
