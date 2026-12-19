package dev.inkboard.mealplan.domain;

/** A slot that still has entries cannot be deleted; deactivate it instead. REST: 409. */
public class MealSlotInUseException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MealSlotInUseException(String slotId, long entries) {
        super("meal slot '" + slotId + "' still has " + entries + " entries; deactivate it instead");
    }

    /** An entry was added while the slot was being deleted (the foreign key refused the delete). */
    public MealSlotInUseException(String slotId) {
        super("meal slot '" + slotId + "' still has entries; deactivate it instead");
    }
}
