package dev.inkboard.mealplan.widget;

import dev.inkboard.mealplan.domain.MealSlot;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

/**
 * What the meal plan widget reads. Production: {@link MealWidgetDataService} (database, own
 * transaction); tests and the gallery: in-memory repositories.
 */
public interface MealWidgetData {

    /** All slots, active and inactive, in display order (options of the widget's slot field). */
    List<MealSlot> slots();

    /** The widget's rows for a render at {@code now} in {@code zone}. */
    MealWidgetView view(MealWidgetConfig config, Instant now, ZoneId zone, Locale locale);
}
