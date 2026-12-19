package dev.inkboard.mealplan.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Storage of meal entries ({@code JdbcMealEntryRepository}, table with the primary key
 * {@code (entry_date, slot_id)} and a foreign key to the slot). All methods are called inside the caller's transaction; the
 * services do not manage transactions themselves.
 */
public interface MealEntryRepository {

    /** All entries with {@code from <= date <= toInclusive}, in any order. */
    List<MealEntry> findBetween(LocalDate from, LocalDate toInclusive);

    Optional<MealEntry> find(LocalDate date, String slotId);

    /**
     * Inserts the entry or replaces the one with the same date and slot. Last writer wins on purpose:
     * an entry is one short text per date and slot, and two phones editing the same cell at once is rare.
     *
     * @throws MealSlotNotFoundException if the slot does not exist (any more), e.g. deleted concurrently
     */
    void save(MealEntry entry);

    /**
     * Inserts the entry only if there is no entry for its date and slot; never replaces.
     *
     * <p>Implementation ({@code JdbcMealEntryRepository}): the JDBC helper with PostgreSQL's
     * {@code INSERT ... ON CONFLICT (entry_date, slot_id) DO NOTHING}, {@code true} if one row was written.
     * An entry committed by another request before this statement gives {@code false}; a truly
     * simultaneous, still uncommitted insert of the same key makes it wait for the other transaction, then
     * {@code false} (committed) or {@code true} (rolled back). No error is raised for a conflict, so the
     * caller's transaction stays usable (proven by {@code MealEntryConcurrencyComponentTest}). Never JPA
     * {@code persist} + catching the constraint violation: that marks the JTA transaction rollback-only,
     * and in PostgreSQL a failed statement aborts the whole transaction anyway.
     *
     * @throws MealSlotNotFoundException if the slot does not exist (any more), e.g. deleted concurrently
     * @return whether the entry was inserted
     */
    boolean insertIfAbsent(MealEntry entry);

    /** @return whether an entry existed */
    boolean delete(LocalDate date, String slotId);

    /** Number of entries (any date) in the given slot. */
    long countBySlot(String slotId);

    /** Text and date of every stored entry, in any order; input for autocomplete. */
    List<MealUsage> usageHistory();
}
