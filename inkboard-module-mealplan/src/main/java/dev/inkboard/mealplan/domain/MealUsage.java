package dev.inkboard.mealplan.domain;

import java.time.LocalDate;
import java.util.Objects;

/**
 * One past use of a meal text, the input of {@link MealAutocomplete}. A JPA implementation can load
 * these as a projection ({@code SELECT e.text, e.date FROM ...}) without loading whole entries.
 */
public record MealUsage(String text, LocalDate date) {

    public MealUsage {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(date, "date");
    }
}
