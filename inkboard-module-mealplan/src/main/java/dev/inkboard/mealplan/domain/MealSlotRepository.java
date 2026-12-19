package dev.inkboard.mealplan.domain;

import java.util.List;
import java.util.Optional;

/** Storage of meal slots, implemented with JPA in the M4 integration. */
public interface MealSlotRepository {

    /** All slots, active and inactive, in any order. */
    List<MealSlot> findAll();

    Optional<MealSlot> find(String id);

    /** Inserts the slot or replaces the one with the same id. */
    void save(MealSlot slot);

    /**
     * Deletes the slot. The foreign key of {@code mealplan_entry} keeps it from being deleted while it has
     * entries, also entries another transaction is adding right now (PostgreSQL locks the slot row for the
     * key check of that insert, so this delete waits and then fails).
     *
     * @return whether a slot existed
     * @throws MealSlotInUseException if an entry references the slot
     */
    boolean delete(String id);
}
