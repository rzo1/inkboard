package dev.inkboard.calendar.ical;

import dev.inkboard.calendar.model.FeedProblem;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;

/**
 * Collects feed problems but keeps only the first {@link #MAX}; the rest are counted. A hostile
 * or badly broken feed (10 MiB of broken components) would otherwise produce hundreds of thousands
 * of entries for the status page.
 *
 * <p>Deliberately bends the {@code Collection} contract: {@link #add} always returns {@code true}
 * but stores nothing once the list is full. Internal to the reader and the expander only.
 */
final class ProblemList extends AbstractList<FeedProblem> {

    /** Problems kept per document set; one summary entry is added on top. */
    static final int MAX = 50;

    private final List<FeedProblem> kept = new ArrayList<>();
    private int dropped;
    private String firstDroppedSource = "";

    @Override
    public boolean add(FeedProblem problem) {
        if (kept.size() < MAX) {
            kept.add(problem);
        } else {
            if (dropped == 0) {
                firstDroppedSource = problem.source();
            }
            dropped++;
        }
        return true;
    }

    @Override
    public FeedProblem get(int index) {
        return kept.get(index);
    }

    @Override
    public int size() {
        return kept.size();
    }

    int dropped() {
        return dropped;
    }

    /** The kept problems plus, if any were dropped, one "... and K more" entry. */
    List<FeedProblem> toList() {
        if (dropped == 0) {
            return List.copyOf(kept);
        }
        List<FeedProblem> result = new ArrayList<>(kept);
        result.add(new FeedProblem(firstDroppedSource, "", "… and " + dropped + " more problems (only the first "
                + MAX + " are listed)"));
        return List.copyOf(result);
    }
}
