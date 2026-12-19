package dev.inkboard.mealplan.domain;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The data behind the PWA week view: seven days times the shown slots.
 *
 * @param slots active slots, plus inactive ones that still have entries in this week (so no data is
 *              hidden), in {@link MealSlot#ORDER}
 * @param days  Monday to Sunday
 */
public record WeekPlan(IsoWeek week, List<MealSlot> slots, List<Day> days) {

    public WeekPlan {
        slots = List.copyOf(slots);
        days = List.copyOf(days);
    }

    /**
     * @param entries by slot id, in slot order; only slots that have an entry
     */
    public record Day(LocalDate date, Map<String, MealEntry> entries) {

        public Day {
            entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        }

        public Optional<MealEntry> entry(String slotId) {
            return Optional.ofNullable(entries.get(slotId));
        }
    }
}
