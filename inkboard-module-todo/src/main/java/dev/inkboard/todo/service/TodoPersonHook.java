package dev.inkboard.todo.service;

import dev.inkboard.spi.person.PersonDeletionHook;
import dev.inkboard.spi.person.PersonDeletionPolicy;
import dev.inkboard.spi.person.PersonUsage;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.todo.TodoModule;
import dev.inkboard.todo.domain.PersonDeletionResult;
import dev.inkboard.todo.domain.TodoConflictException;
import dev.inkboard.todo.widget.TodoMessages;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.List;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * When a person is deleted, their todos are appended to the shared household list
 * ({@code items=shared}, the default) or deleted ({@code items=delete}), in the core's deleting
 * transaction. The foreign key {@code todo_item.person_id ... ON DELETE SET NULL} turns an item that a
 * concurrent request assigns to the person meanwhile into a shared one.
 */
@ApplicationScoped
public class TodoPersonHook implements PersonDeletionHook {

    private static final Logger LOG = LogManager.getLogger(TodoPersonHook.class);

    @Inject
    private TodoFacade todos;

    @Override
    public String moduleId() {
        return TodoModule.ID;
    }

    @Override
    public List<PersonUsage> usage(long personId) {
        int count = todos.countByPerson(personId);
        if (count == 0) {
            return List.of();
        }
        return List.of(new PersonUsage(TodoModule.ID, TodoMessages.text("usage.what"), count,
                TodoMessages.text("usage.whenDeleted")));
    }

    @Override
    @Transactional(Transactional.TxType.MANDATORY)
    public void onPersonDeleted(long personId, PersonDeletionPolicy policy) {
        dev.inkboard.todo.domain.PersonDeletionPolicy domainPolicy = policy == PersonDeletionPolicy.DELETE_ITEMS
                ? dev.inkboard.todo.domain.PersonDeletionPolicy.DELETE_ITEMS
                : dev.inkboard.todo.domain.PersonDeletionPolicy.MOVE_TO_SHARED;
        PersonDeletionResult result;
        try {
            result = todos.onPersonDeleted(personId, domainPolicy);
        } catch (TodoConflictException e) {
            throw ApiError.conflict("conflict", "The person's to-dos changed during the deletion, please retry");
        }
        if (result.moved() > 0 || result.deleted() > 0) {
            LOG.info("Todos of deleted person {}: {} moved to the shared list, {} deleted", personId, result.moved(),
                    result.deleted());
        }
    }
}
