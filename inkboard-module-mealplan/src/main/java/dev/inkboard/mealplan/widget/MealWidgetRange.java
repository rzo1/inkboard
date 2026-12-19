package dev.inkboard.mealplan.widget;

import dev.inkboard.mealplan.domain.DateRange;
import dev.inkboard.mealplan.domain.MealWeeks;
import java.time.Instant;
import java.time.ZoneId;

/** Which days the meal plan widget shows. */
public enum MealWidgetRange {
    /** Monday to Sunday of the current ISO week. */
    CURRENT_WEEK,
    /** Today and the six following days. */
    NEXT_7_DAYS;

    public DateRange resolve(Instant now, ZoneId zone) {
        return switch (this) {
            case CURRENT_WEEK -> MealWeeks.currentWeek(now, zone);
            case NEXT_7_DAYS -> MealWeeks.nextSevenDays(now, zone);
        };
    }
}
