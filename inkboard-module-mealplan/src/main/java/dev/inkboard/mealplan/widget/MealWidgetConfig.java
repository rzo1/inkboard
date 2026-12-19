package dev.inkboard.mealplan.widget;

import java.util.List;

/**
 * Configuration of the meal plan widget (the integration reads it from the widget instance's config
 * JSON and declares the matching {@code ConfigSchema}).
 *
 * @param slotIds        slots to show; empty = all active slots. Unknown or inactive ids are ignored,
 *                       so deleting or deactivating a slot never breaks a widget. Columns always follow
 *                       the slot order, not the order in this list.
 * @param range          current week Mon–Sun or next 7 days
 * @param highlightToday mark today's row
 * @param hideEmptyDays  drop days without any entry in the shown slots
 * @param maxTextLength  maximum user-perceived characters (grapheme clusters) per cell including the
 *                       ellipsis; 0 = unlimited
 */
public record MealWidgetConfig(
        List<String> slotIds,
        MealWidgetRange range,
        boolean highlightToday,
        boolean hideEmptyDays,
        int maxTextLength) {

    public static final int DEFAULT_MAX_TEXT_LENGTH = 40;
    public static final int MAX_MAX_TEXT_LENGTH = 500;

    public static final MealWidgetConfig DEFAULT =
            new MealWidgetConfig(List.of(), MealWidgetRange.CURRENT_WEEK, true, false, DEFAULT_MAX_TEXT_LENGTH);

    public MealWidgetConfig {
        slotIds = slotIds == null ? List.of() : List.copyOf(slotIds);
        range = range == null ? MealWidgetRange.CURRENT_WEEK : range;
        if (maxTextLength < 0 || maxTextLength > MAX_MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException("maxTextLength must be 0..." + MAX_MAX_TEXT_LENGTH + ": " + maxTextLength);
        }
    }

    public MealWidgetConfig withSlotIds(List<String> ids) {
        return new MealWidgetConfig(ids, range, highlightToday, hideEmptyDays, maxTextLength);
    }

    public MealWidgetConfig withRange(MealWidgetRange newRange) {
        return new MealWidgetConfig(slotIds, newRange, highlightToday, hideEmptyDays, maxTextLength);
    }

    public MealWidgetConfig withHighlightToday(boolean value) {
        return new MealWidgetConfig(slotIds, range, value, hideEmptyDays, maxTextLength);
    }

    public MealWidgetConfig withHideEmptyDays(boolean value) {
        return new MealWidgetConfig(slotIds, range, highlightToday, value, maxTextLength);
    }

    public MealWidgetConfig withMaxTextLength(int value) {
        return new MealWidgetConfig(slotIds, range, highlightToday, hideEmptyDays, value);
    }
}
