package dev.inkboard.mealplan.domain;

/** A slot with this id exists already. REST: 409. */
public class MealSlotExistsException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MealSlotExistsException(String slotId) {
        super("meal slot '" + slotId + "' exists already");
    }
}
