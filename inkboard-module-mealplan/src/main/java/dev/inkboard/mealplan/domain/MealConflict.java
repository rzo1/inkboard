package dev.inkboard.mealplan.domain;

import java.util.Objects;

/**
 * A copy conflict: the source entry (already moved to the target date) and the different entry that
 * exists there.
 */
public record MealConflict(MealEntry incoming, MealEntry existing) {

    public MealConflict {
        Objects.requireNonNull(incoming, "incoming");
        Objects.requireNonNull(existing, "existing");
    }

    public MealKey key() {
        return incoming.key();
    }
}
