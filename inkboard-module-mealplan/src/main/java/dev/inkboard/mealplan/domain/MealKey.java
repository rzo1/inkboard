package dev.inkboard.mealplan.domain;

import java.time.LocalDate;
import java.util.Objects;

/** Identity of a meal entry: date plus slot. */
public record MealKey(LocalDate date, String slotId) {

    public MealKey {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(slotId, "slotId");
    }
}
