package dev.inkboard.mealplan.domain;

import java.time.LocalDate;

/**
 * An autocomplete suggestion.
 *
 * @param text     the most recently used spelling
 * @param count    how often the meal (in any spelling) was planned
 * @param lastUsed most recent date it was planned
 */
public record MealSuggestion(String text, int count, LocalDate lastUsed) {
}
