package dev.inkboard.todo.persistence;

import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.db.SqlStates;
import dev.inkboard.spi.util.Causes;
import dev.inkboard.todo.TodoModule;
import dev.inkboard.todo.domain.DueDate;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.Priority;
import dev.inkboard.todo.domain.TodoConflictException;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.domain.TodoRepository;
import dev.inkboard.todo.domain.UnknownPersonException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * {@link TodoRepository} with OpenJPA on the module's persistence unit (JTA, the container's
 * DataSource), plus the JDBC helper for the compare-and-set delete.
 *
 * <p>Every entity is detached right after it was read or written, so the persistence context never
 * serves an old copy: a read after a list lock ({@link #findByOwnerForUpdate}) and the compare-and-set
 * in {@link #update} always see the committed state. Writes are flushed at once, so the optimistic
 * check ({@code UPDATE ... WHERE row_version = ?}) fails inside the call as a
 * {@link TodoConflictException}, never later at commit.
 *
 * <p>Runs in the caller's transaction ({@code MANDATORY}); the facade opens it.
 */
@ApplicationScoped
@Transactional(Transactional.TxType.MANDATORY)
public class JpaTodoRepository implements TodoRepository {

    @PersistenceContext(unitName = TodoModule.PERSISTENCE_UNIT)
    private EntityManager em;

    @Inject
    private Jdbc jdbc;

    @Inject
    private Clock clock;

    /** A plain read (MVCC, committed state): never waits for a writer's lock. */
    @Override
    public Optional<TodoItem> findById(long id) {
        TodoItemEntity entity = em.find(TodoItemEntity.class, id);
        if (entity == null) {
            return Optional.empty();
        }
        TodoItem item = toItem(entity);
        em.detach(entity);
        return Optional.of(item);
    }

    /**
     * The first read of a mutation: the item as committed, <b>without</b> a lock. Locks are only ever taken by
     * {@link #lockLists} (the service locks every list a use case touches, in one global order, and then reads the
     * item again): a lock taken here, on the item's own list, before the service knows the other list of a
     * reassignment, would make two crossing reassignments (Anna -> Ben and Ben -> Anna) deadlock.
     */
    @Override
    public Optional<TodoItem> findByIdForUpdate(long id) {
        return findById(id);
    }

    /** Namespace (first key) of the transaction-level advisory locks of the to-do lists. */
    static final int LIST_LOCK_NAMESPACE = 0x546F646F; // "Todo"

    /**
     * Locks the to-do lists of {@code owners} for the rest of the transaction, in the one global order of the module
     * ({@link TodoRepository#LOCK_ORDER}: shared list first, then persons by ascending id), with PostgreSQL
     * transaction-level advisory locks ({@code pg_advisory_xact_lock(namespace, owner)}). A list lock also exists
     * for an empty list (an append to it serializes) and never blocks plain reads (MVCC, rendering). Locking a list
     * this transaction already holds is a no-op; {@code lock_timeout} applies, a timeout or deadlock becomes a
     * {@link TodoConflictException} ("busy, retry").
     */
    @Override
    public void lockLists(Collection<PersonRef> owners) {
        for (PersonRef owner : owners.stream().distinct().sorted(LOCK_ORDER).toList()) {
            try {
                em.createNativeQuery("SELECT 1 FROM (SELECT pg_advisory_xact_lock(?1, ?2)) AS list_lock")
                        .setParameter(1, LIST_LOCK_NAMESPACE)
                        .setParameter(2, lockKey(owner))
                        .getSingleResult();
            } catch (PersistenceException e) {
                throw translate(e, null);
            }
        }
    }

    /** The second key of a list's advisory lock: 0 for the shared list, the person id (folded to 32 bits). */
    static int lockKey(PersonRef owner) {
        if (owner.isShared()) {
            return 0;
        }
        long id = owner.personId();
        // ids beyond 32 bits fold onto others: two lists then share one lock, which only serializes more
        return (int) (id ^ (id >>> 32));
    }

    /** Locks the owner's list ({@link #lockLists}) and reads it. */
    @Override
    public List<TodoItem> findByOwnerForUpdate(PersonRef owner) {
        lockLists(List.of(owner));
        TypedQuery<TodoItemEntity> query = owner.isShared()
                ? em.createQuery("SELECT t FROM TodoItemEntity t WHERE t.personId IS NULL ORDER BY t.id",
                        TodoItemEntity.class)
                : em.createQuery("SELECT t FROM TodoItemEntity t WHERE t.personId = :person ORDER BY t.id",
                        TodoItemEntity.class).setParameter("person", owner.personId());
        try {
            return detached(query.getResultList());
        } catch (PersistenceException e) {
            throw translate(e, null);
        }
    }

    @Override
    public List<TodoItem> findByOwners(Collection<PersonRef> owners) {
        List<Long> ids = owners.stream().filter(owner -> !owner.isShared()).map(PersonRef::personId).toList();
        boolean shared = owners.stream().anyMatch(PersonRef::isShared);
        List<TodoItem> result = new ArrayList<>();
        if (!ids.isEmpty()) {
            result.addAll(detached(em.createQuery("SELECT t FROM TodoItemEntity t WHERE t.personId IN :ids",
                    TodoItemEntity.class).setParameter("ids", ids).getResultList()));
        }
        if (shared) {
            result.addAll(detached(em.createQuery("SELECT t FROM TodoItemEntity t WHERE t.personId IS NULL",
                    TodoItemEntity.class).getResultList()));
        }
        return result;
    }

    @Override
    public List<TodoItem> findAll() {
        return detached(em.createQuery("SELECT t FROM TodoItemEntity t", TodoItemEntity.class).getResultList());
    }

    /** Number of items (open and done) of one person, for the deletion dialog. */
    public int countByPerson(long personId) {
        return em.createQuery("SELECT COUNT(t) FROM TodoItemEntity t WHERE t.personId = :person", Long.class)
                .setParameter("person", personId).getSingleResult().intValue();
    }

    @Override
    public TodoItem insert(TodoItem item) {
        if (item.id() != null) {
            throw new IllegalArgumentException("a new todo has no id");
        }
        TodoItemEntity entity = new TodoItemEntity(item.createdAt().toEpochMilli());
        copy(item, entity);
        entity.setVersion(item.version());
        try {
            em.persist(entity);
            em.flush();
        } catch (PersistenceException e) {
            throw translate(e, item.id());
        }
        TodoItem stored = toItem(entity);
        em.detach(entity);
        return stored;
    }

    @Override
    public TodoItem update(TodoItem item) {
        if (item.id() == null) {
            throw new IllegalArgumentException("only stored todos can be updated");
        }
        TodoItemEntity entity = em.find(TodoItemEntity.class, item.id());
        if (entity == null) {
            throw new TodoConflictException("todo " + item.id() + " was deleted meanwhile");
        }
        if (entity.getRowVersion() != item.rowVersion()) {
            TodoItem current = toItem(entity);
            em.detach(entity);
            throw new TodoConflictException("todo " + item.id() + " was changed meanwhile", current);
        }
        copy(item, entity);
        entity.setVersion(item.version());
        entity.setUpdatedMs(clock.millis());
        try {
            // UPDATE ... WHERE id = ? AND row_version = ?: a write committed after our read fails here
            em.flush();
        } catch (PersistenceException e) {
            throw translate(e, item.id());
        }
        TodoItem stored = toItem(entity);
        em.detach(entity);
        return stored;
    }

    @Override
    public boolean delete(long id, long expectedRowVersion) {
        // compare-and-set with the JDBC helper (same JTA transaction): never a bulk delete by id alone
        TodoItemEntity managed = em.find(TodoItemEntity.class, id);
        if (managed != null) {
            em.detach(managed);
        }
        int deleted = jdbc.update("DELETE FROM todo_item WHERE id = ? AND row_version = ?", id, expectedRowVersion);
        if (deleted == 1) {
            return true;
        }
        Optional<TodoItem> current = findById(id);
        if (current.isEmpty()) {
            return false;
        }
        throw new TodoConflictException("todo " + id + " was changed meanwhile", current.get());
    }

    private RuntimeException translate(PersistenceException e, Long id) {
        for (Throwable cause : Causes.chain(e)) {
            // the only foreign key of todo_item is the owner: the person is gone (e.g. deleted concurrently;
            // PostgreSQL's key check waited for that transaction)
            if (cause instanceof SQLException sql && SqlStates.FOREIGN_KEY_VIOLATION.equals(sql.getSQLState())) {
                return new UnknownPersonException();
            }
            // lock_timeout (55P03), deadlock (40P01), serialization failure (40001)
            if (cause instanceof SQLException sql && sql.getSQLState() != null
                    && SqlStates.CONCURRENCY_FAILURES.contains(sql.getSQLState())) {
                return new TodoConflictException("the to-do list is busy, please retry");
            }
            if (cause instanceof jakarta.persistence.OptimisticLockException
                    || cause instanceof org.apache.openjpa.util.OptimisticException) {
                return new TodoConflictException("todo " + id + " was changed meanwhile");
            }
            if (cause instanceof jakarta.persistence.PessimisticLockException
                    || cause instanceof jakarta.persistence.LockTimeoutException) {
                return new TodoConflictException("the to-do list is busy, please retry");
            }
        }
        return e;
    }

    private List<TodoItem> detached(List<TodoItemEntity> entities) {
        List<TodoItem> items = new ArrayList<>(entities.size());
        for (TodoItemEntity entity : entities) {
            items.add(toItem(entity));
            em.detach(entity);
        }
        return items;
    }

    private static void copy(TodoItem item, TodoItemEntity entity) {
        entity.setPersonId(item.owner().personId());
        entity.setTitle(item.title());
        entity.setNotes(item.notes());
        DueDate due = item.due();
        entity.setDueDate(due == null ? null : due.date());
        entity.setDueMinute(due == null || due.time() == null ? null : due.time().toSecondOfDay() / 60);
        entity.setPriority(item.priority().name());
        entity.setDone(item.done());
        entity.setDoneMs(item.doneAt() == null ? null : item.doneAt().toEpochMilli());
        entity.setPosition(item.position());
    }

    static TodoItem toItem(TodoItemEntity e) {
        DueDate due = null;
        if (e.getDueDate() != null) {
            due = new DueDate(e.getDueDate(),
                    e.getDueMinute() == null ? null : LocalTime.ofSecondOfDay(e.getDueMinute() * 60L));
        }
        TodoContent content = new TodoContent(e.getTitle(), e.getNotes(), due, Priority.valueOf(e.getPriority()));
        return new TodoItem(e.getId(), PersonRef.ofNullable(e.getPersonId()), content, e.isDone(),
                e.getDoneMs() == null ? null : Instant.ofEpochMilli(e.getDoneMs()), e.getPosition(),
                Instant.ofEpochMilli(e.getCreatedMs()), e.getVersion(), e.getRowVersion());
    }
}
