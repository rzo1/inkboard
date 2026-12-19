package dev.inkboard.mealplan.domain;

/**
 * What "copy week" does when the target already has a <em>different</em> entry for the same day and
 * slot. A target entry with the same text and notes is never a conflict (it is reported as unchanged),
 * which makes every policy idempotent.
 */
public enum ConflictPolicy {
    /** Keep the existing target entry, copy everything else. */
    SKIP_EXISTING,
    /** Replace the existing target entry with the source entry. */
    OVERWRITE,
    /**
     * Write nothing and report the conflicts ({@link CopyConflictException}). This is all-or-nothing only
     * because {@link MealPlanService#copyWeek} <b>MUST</b> run inside one transaction: conflicts visible
     * in the initial read are reported before anything is written, but a conflict that appears
     * concurrently is reported after some inserts, and only the rollback undoes them. The exception is a
     * runtime exception, so a {@code @Transactional} boundary rolls back; it must not be caught inside
     * that boundary (map it to 409 with an {@code ExceptionMapper}, which runs outside the transaction).
     */
    FAIL
}
