package dev.inkboard.mealplan.domain;

/** Unknown slot id. REST: 404 for slot endpoints, 400 when an entry references it. */
public class MealSlotNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MealSlotNotFoundException(String slotId) {
        super("unknown meal slot '" + slotId + "'");
    }
}
