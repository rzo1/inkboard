package dev.inkboard.mealplan.domain;

import java.util.List;

/**
 * Thrown by {@link ConflictPolicy#FAIL} when the target week has different entries. Do not catch it
 * inside the transaction boundary of {@link MealPlanService#copyWeek}: the rollback is what undoes inserts
 * made before a concurrently appearing conflict was found; map it with a JAX-RS {@code ExceptionMapper}
 * (outside the transaction). Once rolled back, nothing has been
 * written. The REST layer maps it to 409 with the list of conflicts.
 */
public class CopyConflictException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient List<MealConflict> conflicts;

    public CopyConflictException(List<MealConflict> conflicts) {
        super(conflicts.size() + " conflicting meal entr" + (conflicts.size() == 1 ? "y" : "ies") + " in the target week");
        this.conflicts = List.copyOf(conflicts);
    }

    public List<MealConflict> conflicts() {
        return conflicts;
    }
}
