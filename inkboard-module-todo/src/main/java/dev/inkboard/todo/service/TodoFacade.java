package dev.inkboard.todo.service;

import dev.inkboard.spi.person.PersonDirectory;
import dev.inkboard.todo.domain.PersonDeletionPolicy;
import dev.inkboard.todo.domain.PersonDeletionResult;
import dev.inkboard.todo.domain.PersonRef;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.domain.TodoMove;
import dev.inkboard.todo.domain.TodoService;
import dev.inkboard.todo.persistence.JpaTodoRepository;
import dev.inkboard.todo.widget.TodoWidgetConfig;
import dev.inkboard.todo.widget.TodoWidgetSource;
import dev.inkboard.todo.widget.TodoWidgetView;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The transactional boundary of the TODO module: every public method is one JTA transaction around one
 * use case of the domain {@link TodoService} (plain Java, tested with in-memory fakes) on the JPA
 * repository. A {@code TodoConflictException} or any other runtime exception rolls the transaction back.
 */
@ApplicationScoped
@Transactional
public class TodoFacade implements TodoWidgetSource {

    /** Which items of a list a query returns. */
    public enum Status {
        ALL, OPEN, DONE;

        boolean accepts(TodoItem item) {
            return this == ALL || (this == OPEN) != item.done();
        }
    }

    /** One owner's list, for the PWA. */
    public record OwnerList(PersonRef owner, List<TodoItem> items, int open, int done) {
    }

    /** Result of a move: the moved item and its whole list in the new order. */
    public record Moved(TodoItem item, List<TodoItem> list) {
    }

    @Inject
    private JpaTodoRepository repository;

    @Inject
    private PersonDirectory persons;

    @Inject
    private Clock clock;

    private TodoService service() {
        return new TodoService(repository, clock);
    }

    /** Items of the given owners (all owners if empty), each list in its order; persons by id, shared last. */
    public List<TodoItem> items(Collection<PersonRef> owners, Status status) {
        List<TodoItem> found = owners.isEmpty() ? repository.findAll() : repository.findByOwners(owners);
        List<TodoItem> sorted = new ArrayList<>(found.stream().filter(status::accepts).toList());
        sorted.sort(java.util.Comparator.comparing(TodoItem::owner, PersonRef.ORDER).thenComparing(TodoItem.LIST_ORDER));
        return sorted;
    }

    /**
     * One list per person of the household (in the persons' sort order) plus the shared list at the end,
     * also when empty.
     */
    public List<OwnerList> lists(Status status) {
        List<PersonRef> owners = new ArrayList<>();
        persons.persons().forEach(person -> owners.add(PersonRef.person(person.id())));
        owners.add(PersonRef.SHARED);
        List<TodoItem> all = repository.findAll();
        List<OwnerList> lists = new ArrayList<>();
        for (PersonRef owner : owners) {
            List<TodoItem> mine = all.stream().filter(item -> item.owner().equals(owner))
                    .sorted(TodoItem.LIST_ORDER).toList();
            int done = (int) mine.stream().filter(TodoItem::done).count();
            lists.add(new OwnerList(owner, mine.stream().filter(status::accepts).toList(), mine.size() - done, done));
        }
        return lists;
    }

    public TodoItem get(long id) {
        return service().get(id);
    }

    public Optional<TodoItem> find(long id) {
        return repository.findById(id);
    }

    /** Quick add at the end of the owner's list. */
    public TodoItem create(PersonRef owner, TodoContent content) {
        requireOwner(owner);
        return service().create(owner, content);
    }

    /**
     * Saves the edit form: content and, if {@code newOwner} is given and differs, the owner (the item
     * goes to the end of the new list). One transaction, checked against the content version the form
     * was loaded with.
     */
    public TodoItem update(long id, long expectedVersion, TodoContent content, PersonRef newOwner) {
        Objects.requireNonNull(content, "content");
        TodoService service = service();
        if (newOwner != null) {
            // both lists before the first step, in the global order (edit alone would lock only the item's list,
            // and the reassignment would then lock the other one out of order: crossing moves would deadlock)
            service.lockedItem(id, newOwner);
        }
        TodoItem edited = service.edit(id, expectedVersion, content);
        if (newOwner == null || newOwner.equals(edited.owner())) {
            return edited;
        }
        requireOwner(newOwner);
        return service.reassign(id, edited.version(), newOwner);
    }

    /** Checks off ({@code done}) or opens an item again. */
    public TodoItem setDone(long id, long expectedVersion, boolean done) {
        return done ? service().checkOff(id, expectedVersion) : service().uncheck(id, expectedVersion);
    }

    public Moved move(long id, long expectedVersion, TodoMove move) {
        TodoService service = service();
        TodoItem moved = service.move(id, expectedVersion, move);
        return new Moved(moved, service.list(moved.owner()));
    }

    /** {@code false} if the item did not exist (any more). */
    public boolean delete(long id, long expectedVersion) {
        return service().delete(id, expectedVersion);
    }

    public int countByPerson(long personId) {
        return repository.countByPerson(personId);
    }

    /** Runs inside the core's person deletion transaction (the hook calls it). */
    @Transactional(Transactional.TxType.MANDATORY)
    public PersonDeletionResult onPersonDeleted(long personId, PersonDeletionPolicy policy) {
        return service().onPersonDeleted(PersonRef.person(personId), policy);
    }

    @Override
    public TodoWidgetView view(TodoWidgetConfig config, Instant now, ZoneId zone) {
        return service().widget(config, now, zone);
    }

    private void requireOwner(PersonRef owner) {
        if (!owner.isShared() && persons.find(owner.personId()).isEmpty()) {
            throw new IllegalArgumentException("personId: no such person");
        }
    }
}
