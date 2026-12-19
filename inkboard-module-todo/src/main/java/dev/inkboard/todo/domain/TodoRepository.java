package dev.inkboard.todo.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Storage of todo items, implemented with JPA in the M6 integration. All methods run in the caller's
 * transaction; the service does not manage transactions.
 *
 * <p>Concurrency contract (what keeps the order intact under concurrent edits):
 * <ul>
 *   <li>{@link #update} and {@link #delete} are optimistic compare-and-sets on
 *       {@link TodoItem#rowVersion()}: they fail with {@link TodoConflictException} if the stored row
 *       version differs, and {@code update} never re-creates a deleted item. JPA: {@code rowVersion} is
 *       the {@code @Version} attribute; load the managed entity with {@code find}, compare the row
 *       version, then copy the fields (update) or {@code em.remove} it (delete) and let the flush check
 *       the version ({@code OptimisticLockException} → {@code TodoConflictException}). Alternatively
 *       for delete, the JDBC helper with {@code DELETE FROM todo_item WHERE id = ? AND row_version = ?}
 *       (0 rows and the row still exists → conflict). Never a bulk {@code DELETE ... WHERE id = ?}
 *       without the version, and never {@code merge} a detached copy of a deleted row.
 *       {@link TodoItem#version()} (the client-facing content version) is an ordinary column that the
 *       service maintains.</li>
 *   <li>{@link #lockLists} locks whole lists (JPA implementation: PostgreSQL transaction-level advisory locks,
 *       also for an empty list) for the rest of the transaction, so two reorders or appends of the same list
 *       serialize instead of one failing. The service locks <em>every</em> list a use case touches before it
 *       reads, in {@link #LOCK_ORDER} (shared first, then persons by ascending id): crossing reassignments and a
 *       person deletion racing a reassignment can therefore not deadlock (M9 final review). Without the lock the
 *       optimistic check still prevents corruption; it only turns the race into a 409. The order stays total
 *       ({@link TodoItem#LIST_ORDER}: position, then id) and the next append respaces a list with equal
 *       positions.</li>
 *   <li>{@link #findByOwnerForUpdate} locks its list and reads it; {@link #findByIdForUpdate} and
 *       {@link #findById} are plain reads and never wait for a writer.</li>
 *   <li><b>Required for M6:</b> the owner column is {@code person_id BIGINT NULL REFERENCES core_person
 *       (id) ON DELETE SET NULL} ({@code NULL} = shared). {@link TodoService#onPersonDeleted} re-reads
 *       until the person owns nothing. An assignment that a concurrent transaction commits after the
 *       last read is left to the foreign key, which is race-safe on PostgreSQL: the FK check locks the
 *       parent row {@code FOR KEY SHARE}, so the deletion waits for an uncommitted assignment (and its
 *       cascade then makes the item shared), or an assignment waits for an uncommitted deletion and
 *       fails with SQL state 23503 ({@code UnknownPersonException}, 400 {@code unknown_person};
 *       {@code TodoRaceAdversaryComponentTest}). Items that the foreign key moves to shared keep their
 *       old positions; the order stays total and the next append respaces the shared list.</li>
 * </ul>
 */
public interface TodoRepository {

    /** A plain read, without locks. */
    Optional<TodoItem> findById(long id);

    /**
     * The global lock order of the to-do lists: the shared list first, then persons by ascending id. Every
     * transaction that locks more than one list takes the locks in this order ({@link #lockLists}).
     */
    java.util.Comparator<PersonRef> LOCK_ORDER = java.util.Comparator.comparing(PersonRef::personId,
            java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()));

    /**
     * The first read of a mutation, before the lists are locked: never takes a lock (a lock on the item's own list
     * here would be out of the global order for a reassignment). Default: {@link #findById}.
     */
    default Optional<TodoItem> findByIdForUpdate(long id) {
        return findById(id);
    }

    /**
     * Locks the lists of {@code owners} for the rest of the transaction, in {@link #LOCK_ORDER}, where supported
     * (also an empty list). Plain reads never wait for these locks. Default: no locks.
     */
    default void lockLists(Collection<PersonRef> owners) {
    }

    /**
     * All items (open and done) of one owner, in any order, with the owner's list locked ({@link #lockLists}) where
     * supported.
     */
    List<TodoItem> findByOwnerForUpdate(PersonRef owner);

    /** All items of the given owners, in any order. */
    List<TodoItem> findByOwners(Collection<PersonRef> owners);

    /** All items, in any order. */
    List<TodoItem> findAll();

    /**
     * Inserts a new item.
     *
     * @param item with {@code id == null}
     * @return the stored item with its id and row version
     */
    TodoItem insert(TodoItem item);

    /**
     * Updates an existing item if its stored row version equals {@code item.rowVersion()}.
     *
     * @return the stored item with the incremented row version
     * @throws TodoConflictException if the row version differs or the item no longer exists
     */
    TodoItem update(TodoItem item);

    /**
     * Deletes the item if its stored row version equals {@code expectedRowVersion}.
     *
     * @return {@code true} if deleted, {@code false} if there is no such item (any more)
     * @throws TodoConflictException if the item exists with another row version
     */
    boolean delete(long id, long expectedRowVersion);
}
