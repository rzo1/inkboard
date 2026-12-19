package dev.inkboard.todo.domain;

import dev.inkboard.todo.widget.TodoWidgetConfig;
import dev.inkboard.todo.widget.TodoWidgetModel;
import dev.inkboard.todo.widget.TodoWidgetView;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Todo use cases behind the REST API, the PWA and the widget.
 *
 * <p>Each public method is one unit of work and is meant to run in one transaction (the CDI
 * integration makes them {@code @Transactional}).
 *
 * <p>Concurrency, two versions per item:
 * <ul>
 *   <li>{@link TodoItem#version()}, the <em>content version</em>, is what clients see and send back as
 *       {@code expectedVersion} with every mutation ({@code edit}, {@code checkOff}, {@code uncheck},
 *       {@code delete}, {@code move}, {@code reassign}; REST: an {@code If-Match} header or a
 *       {@code version} field). If it differs, the call fails with {@link TodoConflictException}
 *       carrying the current item, so a stale edit form can never silently overwrite a change made on
 *       another phone. Content changes (edit, check off, uncheck, reassign, moving a deleted person's
 *       items) increment it; moves and renumbering do <em>not</em>, so reordering on one phone never
 *       turns a check-off on another phone into a 409. Concurrent moves of the same item need no
 *       version: both are relative to anchors and resolved against the current list, the later one
 *       wins, nothing is corrupted.</li>
 *   <li>{@link TodoItem#rowVersion()} is the internal optimistic lock ({@code @Version}): every
 *       repository write ({@link TodoRepository#update}, {@link TodoRepository#delete}) is a
 *       compare-and-set on it, which catches races between this service's read and its write, also
 *       for deletes.</li>
 * </ul>
 * Clients never send positions. A concurrent change therefore either serializes (row lock) or fails
 * with a conflict (the transaction rolls back); it can never leave lost items, duplicated items, an
 * undefined order or a silently lost edit.
 */
public class TodoService {

    /** Re-reads in {@link #onPersonDeleted} before giving up. */
    public static final int DELETION_PASSES = 3;

    private final TodoRepository repository;
    private final Clock clock;

    public TodoService(TodoRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** One owner's list (open and done) in list order. */
    public List<TodoItem> list(PersonRef owner) {
        return sorted(repository.findByOwners(List.of(owner)));
    }

    public TodoItem get(long id) {
        return repository.findById(id).orElseThrow(() -> new TodoNotFoundException(id));
    }

    /** The read of a mutation: the item with its list locked (and {@code other}'s, if given). */
    private TodoItem getForUpdate(long id, PersonRef other) {
        return lockedItem(id, other).orElseThrow(() -> new TodoNotFoundException(id));
    }

    /**
     * Locks the item's list and, if given, {@code other}'s list, in the global lock order
     * ({@link TodoRepository#LOCK_ORDER}), before the item is read for good: no use case ever holds one list and
     * then waits for a list earlier in the order. Use it before a use case that touches two lists in several steps
     * (edit plus reassign); the steps lock again, which is a no-op for held locks.
     *
     * @throws TodoConflictException if the item moved to another list between the first read and the lock
     */
    public Optional<TodoItem> lockedItem(long id, PersonRef other) {
        Optional<TodoItem> seen = repository.findByIdForUpdate(id);
        if (seen.isEmpty()) {
            return seen;
        }
        PersonRef owner = seen.get().owner();
        repository.lockLists(other == null ? List.of(owner) : List.of(owner, other));
        Optional<TodoItem> item = repository.findById(id);
        if (item.isPresent() && !item.get().owner().equals(owner)) {
            // moved by a transaction that committed between the first read and the lock (or by the foreign key);
            // locking its new list now could break the global order
            throw new TodoConflictException("todo " + id + " was moved to another list meanwhile, retry", item.get());
        }
        return item;
    }

    /** Quick add: appends a new open item to the end of the owner's list. */
    public TodoItem create(PersonRef owner, TodoContent content) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(content, "content");
        long position = appendPosition(owner);
        return repository.insert(TodoItem.create(owner, content, position, clock.instant()));
    }

    /**
     * Replaces title, notes, due date and priority; keeps owner, position and done state.
     *
     * @param expectedVersion the version the client's edit form was loaded with
     * @throws TodoConflictException if the item was changed since
     */
    public TodoItem edit(long id, long expectedVersion, TodoContent content) {
        Objects.requireNonNull(content, "content");
        TodoItem item = getExpected(id, expectedVersion);
        if (item.content().equals(content)) {
            return item;
        }
        return repository.update(item.withContent(content).nextContentVersion());
    }

    /**
     * Checks the item off now. An already done item keeps its original done-at (nothing is written).
     *
     * @throws TodoConflictException if the item was changed since the client saw {@code expectedVersion}
     */
    public TodoItem checkOff(long id, long expectedVersion) {
        TodoItem item = getExpected(id, expectedVersion);
        return item.done() ? item : repository.update(item.checkedOff(clock.instant()).nextContentVersion());
    }

    /**
     * Opens a done item again (done-at is cleared). An open item stays as it is (nothing is written).
     *
     * @throws TodoConflictException if the item was changed since the client saw {@code expectedVersion}
     */
    public TodoItem uncheck(long id, long expectedVersion) {
        TodoItem item = getExpected(id, expectedVersion);
        return item.done() ? repository.update(item.reopened().nextContentVersion()) : item;
    }

    /**
     * Deletes the item if it is still the version the client saw.
     *
     * @return whether the item existed; {@code false} if it is already gone (idempotent retry)
     * @throws TodoConflictException if the item was changed since the client saw {@code expectedVersion}
     */
    public boolean delete(long id, long expectedVersion) {
        TodoItem item = lockedItem(id, null).orElse(null);
        if (item == null) {
            return false;
        }
        requireVersion(item, expectedVersion);
        try {
            // compare-and-set on the row version: a change committed after our read is not destroyed;
            // false = the item vanished in between, which is the idempotent outcome
            return repository.delete(id, item.rowVersion());
        } catch (TodoConflictException e) {
            throw new TodoConflictException(e.getMessage(), repository.findById(id).orElse(null));
        }
    }

    /**
     * Moves an item within its owner's list. Writes one row, or respaces a small window around the
     * target place when the gap is used up ({@link TodoOrdering#respace}). Does not change any content
     * version.
     *
     * @param expectedVersion the content version of the moved item as the client saw it (anchors need
     *                        none)
     * @throws TodoConflictException if the item changed since, or the anchor is not (any more) in the
     *                               same list
     */
    public TodoItem move(long id, long expectedVersion, TodoMove move) {
        Objects.requireNonNull(move, "move");
        TodoItem found = getExpected(id, expectedVersion);
        if (move.anchorId() != null && move.anchorId() == id) {
            throw new IllegalArgumentException("an item cannot be moved relative to itself");
        }
        List<TodoItem> list = sorted(repository.findByOwnerForUpdate(found.owner()));
        int currentIndex = indexOf(list, id);
        if (currentIndex < 0) {
            throw new TodoConflictException("todo " + id + " was moved to another list or deleted meanwhile");
        }
        TodoItem item = list.get(currentIndex);
        requireVersion(item, expectedVersion);
        List<TodoItem> others = new ArrayList<>(list);
        others.remove(currentIndex);
        int index = switch (move.kind()) {
            case TOP -> 0;
            case BOTTOM -> others.size();
            case BEFORE -> anchorIndex(others, move.anchorId());
            case AFTER -> anchorIndex(others, move.anchorId()) + 1;
        };
        if (index == currentIndex) {
            return item;
        }
        OptionalLong position = TodoOrdering.positionAt(others, index);
        if (position.isPresent()) {
            return repository.update(item.withPosition(position.getAsLong()));
        }
        List<TodoItem> ordered = new ArrayList<>(others);
        ordered.add(index, item);
        return writePositions(ordered, TodoOrdering.respace(ordered, index), id);
    }

    /**
     * Moves an item to another person's (or the shared) list, at its end. The integration must make
     * sure {@code newOwner} exists (the foreign key does that, see {@link TodoRepository}).
     *
     * @throws TodoConflictException if the item was changed since the client saw {@code expectedVersion}
     */
    public TodoItem reassign(long id, long expectedVersion, PersonRef newOwner) {
        Objects.requireNonNull(newOwner, "newOwner");
        TodoItem item = getExpected(id, expectedVersion, newOwner);
        if (item.owner().equals(newOwner)) {
            return item;
        }
        return repository.update(item.withOwner(newOwner, appendPosition(newOwner)).nextContentVersion());
    }

    /**
     * Handles the deletion of a person (called by the integration when the core deletes a person, in
     * the same transaction). Server-side, so no expected versions.
     *
     * <p>Items assigned to the person by a concurrent request after the first read are caught by a
     * final re-read: the method repeats until the person owns nothing (at most {@value #DELETION_PASSES}
     * passes, then a conflict). The remaining window between the last read and the commit is left to
     * the foreign key {@code person_id REFERENCES core_person ON DELETE SET NULL}, which is race-safe on
     * PostgreSQL (see {@link TodoRepository}).
     *
     * @param policy {@link PersonDeletionPolicy#DEFAULT} unless the user chose otherwise
     */
    public PersonDeletionResult onPersonDeleted(PersonRef person, PersonDeletionPolicy policy) {
        Objects.requireNonNull(person, "person");
        Objects.requireNonNull(policy, "policy");
        if (person.isShared()) {
            throw new IllegalArgumentException("the shared list is not a person");
        }
        int moved = 0;
        int deleted = 0;
        // both lists up front, in the global order (shared first): a reassignment shared -> this person locks them
        // in the same order, so the two cannot deadlock
        repository.lockLists(policy == PersonDeletionPolicy.DELETE_ITEMS
                ? List.of(person) : List.of(PersonRef.SHARED, person));
        for (int pass = 0; pass < DELETION_PASSES; pass++) {
            List<TodoItem> items = sorted(repository.findByOwnerForUpdate(person));
            if (items.isEmpty()) {
                return new PersonDeletionResult(person, policy, moved, deleted);
            }
            if (policy == PersonDeletionPolicy.DELETE_ITEMS) {
                for (TodoItem item : items) {
                    if (repository.delete(item.id(), item.rowVersion())) {
                        deleted++;
                    }
                }
            } else {
                moveToShared(items);
                moved += items.size();
            }
        }
        throw new TodoConflictException("person " + person + " keeps receiving todos during deletion, retry");
    }

    private void moveToShared(List<TodoItem> items) {
        List<TodoItem> shared = sorted(repository.findByOwnerForUpdate(PersonRef.SHARED));
        long last = shared.isEmpty() ? 0 : shared.getLast().position();
        if (hasTies(shared) || last < 0 || last > Long.MAX_VALUE - TodoOrdering.GAP * (items.size() + 1L)) {
            writeRenumbered(shared, null);
            last = shared.size() * TodoOrdering.GAP;
        }
        for (TodoItem item : items) {
            last += TodoOrdering.GAP;
            repository.update(item.withOwner(PersonRef.SHARED, last).nextContentVersion());
        }
    }

    /** Widget data for a render at {@code now} in the target zone. */
    public TodoWidgetView widget(TodoWidgetConfig config, Instant now, ZoneId zone) {
        List<TodoItem> items = config.allPersons()
                ? repository.findAll()
                : repository.findByOwners(config.persons());
        return TodoWidgetModel.build(items, config, now, zone);
    }

    private TodoItem getExpected(long id, long expectedVersion) {
        return getExpected(id, expectedVersion, null);
    }

    private TodoItem getExpected(long id, long expectedVersion, PersonRef other) {
        TodoItem item = getForUpdate(id, other);
        requireVersion(item, expectedVersion);
        return item;
    }

    /** Compares the client's expected version with the content version. */
    private static void requireVersion(TodoItem item, long expectedVersion) {
        if (item.version() != expectedVersion) {
            throw new TodoConflictException("todo " + item.id() + " was changed elsewhere (version "
                    + item.version() + ", expected " + expectedVersion + ")", item);
        }
    }

    private long appendPosition(PersonRef owner) {
        List<TodoItem> list = sorted(repository.findByOwnerForUpdate(owner));
        // equal positions (items the foreign key moved here, or written by an older version): respace
        OptionalLong position = hasTies(list) ? OptionalLong.empty() : TodoOrdering.positionAt(list, list.size());
        if (position.isPresent()) {
            return position.getAsLong();
        }
        writeRenumbered(list, null);
        return (list.size() + 1L) * TodoOrdering.GAP;
    }

    /**
     * Writes {@link TodoOrdering#renumber} of {@code ordered}, only the rows whose position changes.
     *
     * @return the stored version of item {@code id} ({@code null} if {@code id} is {@code null})
     */
    private TodoItem writeRenumbered(List<TodoItem> ordered, Long id) {
        return writePositions(ordered, TodoOrdering.renumber(ordered), id);
    }

    /**
     * Writes the rows of {@code renumbered} whose position differs from {@code ordered} (same items, same
     * order).
     *
     * @return the stored version of item {@code id} ({@code null} if {@code id} is {@code null})
     */
    private TodoItem writePositions(List<TodoItem> ordered, List<TodoItem> renumbered, Long id) {
        TodoItem result = null;
        for (int i = 0; i < renumbered.size(); i++) {
            TodoItem target = renumbered.get(i);
            TodoItem stored = target.position() == ordered.get(i).position() ? ordered.get(i) : repository.update(target);
            if (id != null && id.equals(stored.id())) {
                result = stored;
            }
        }
        return result;
    }

    /** Whether two items of the sorted list share a position. */
    static boolean hasTies(List<TodoItem> sorted) {
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i).position() == sorted.get(i - 1).position()) {
                return true;
            }
        }
        return false;
    }

    private static int anchorIndex(List<TodoItem> others, long anchorId) {
        int index = indexOf(others, anchorId);
        if (index < 0) {
            throw new TodoConflictException("anchor todo " + anchorId + " is not in this list any more");
        }
        return index;
    }

    private static int indexOf(List<TodoItem> list, long id) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id() != null && list.get(i).id() == id) {
                return i;
            }
        }
        return -1;
    }

    private static List<TodoItem> sorted(List<TodoItem> items) {
        List<TodoItem> copy = new ArrayList<>(items);
        copy.sort(TodoItem.LIST_ORDER);
        return copy;
    }
}
