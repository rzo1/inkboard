package dev.inkboard.spi.person;

import java.util.List;

/**
 * Lets a module handle its own data when a person is deleted. Every module that assigns items to
 * persons implements it as a CDI bean (any scope); the core finds all of them.
 *
 * <p>When the admin deletes a person ({@code DELETE /api/admin/persons/{id}}), the core, inside
 * <b>one</b> JTA transaction:
 * <ol>
 *   <li>calls {@link #onPersonDeleted} of every hook (ordered by {@link #moduleId()}),</li>
 *   <li>then deletes the person row.</li>
 * </ol>
 * If any hook throws, the transaction is rolled back: the person and all module data stay as they
 * were, and the admin gets an error. Hooks must therefore do their work with the JTA DataSource
 * (JPA unit with {@code jta-data-source}, or the {@code Jdbc} helper) and must not start their own
 * transactions ({@code @Transactional(MANDATORY)} or no annotation).
 *
 * <p>After the call no item of the module may still belong to the person: it becomes
 * {@link PersonRef#SHARED} or is removed, as the module documents and {@code policy} asks. As a
 * safety net a module's person columns should reference {@code core_person (id)} with
 * {@code ON DELETE SET NULL}, so an item that a concurrent transaction assigns to the person while it
 * is deleted becomes shared as well (or that assignment fails).
 */
public interface PersonDeletionHook {

    /** The module this hook belongs to (for ordering and for the usage report). */
    String moduleId();

    /**
     * What of the person's data the module holds, for the confirmation dialog of the web UI
     * ("Anna owns 2 calendars"). Read-only. Empty if the person owns nothing in this module.
     */
    default List<PersonUsage> usage(long personId) {
        return List.of();
    }

    /**
     * Moves or removes the person's items. Runs inside the deleting transaction.
     *
     * @param policy what the admin chose for items that can either be shared or deleted; a module for
     *               which only one behaviour makes sense (the calendar always shares subscriptions)
     *               documents that and may ignore it
     */
    void onPersonDeleted(long personId, PersonDeletionPolicy policy);
}
