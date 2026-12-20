package dev.inkboard.todo.web;

import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.JsonRequests;
import dev.inkboard.todo.domain.TodoConflictException;
import dev.inkboard.todo.domain.UnknownPersonException;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.domain.TodoMove;
import dev.inkboard.todo.domain.TodoNotFoundException;
import dev.inkboard.todo.service.TodoFacade;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import jakarta.transaction.TransactionalException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Admin API of the TODO module (behind the core's admin session and CSRF check).
 *
 * <pre>
 * GET    /api/admin/todos?person=1&amp;person=shared&amp;status=open|done|all   Todo[] (persons by id, shared last; list order)
 * GET    /api/admin/todos/lists?status=open|done|all     [{personId, open, done, items: Todo[]}]: every person + shared
 * POST   /api/admin/todos                                TodoInput -> 201 Todo (appended to the owner's list)
 * GET    /api/admin/todos/{id}                           Todo (ETag "version")
 * PUT    /api/admin/todos/{id}            If-Match       TodoInput (personId only if it changes) -> Todo
 * PUT    /api/admin/todos/{id}/done       If-Match       {done: true|false} -> Todo
 * PUT    /api/admin/todos/{id}/position   If-Match       {move: top|bottom|before|after, anchorId?} -> {item, items}
 * DELETE /api/admin/todos/{id}            If-Match       204 (also when already gone)
 * DELETE /api/admin/todos/{id}?version=3                  the same, the version as a query parameter
 * </pre>
 *
 * <p>Every change of an existing item carries the item's content {@code version} as the client saw it,
 * in {@code If-Match} ({@code "3"}, {@code W/"3"} or {@code 3}) or as {@code version} in the body (for
 * {@code DELETE}, which has no body: the query parameter {@code version}, used by the admin UI whose API client
 * sends no custom headers); a
 * mutation without either is refused with 428 {@code precondition_required}. A stale version gives
 * 409 {@code conflict} with the current item in {@code current} ({@code null} if it was deleted), so
 * the PWA can show what changed elsewhere.
 */
@ApplicationScoped
public class TodoApi {

    /**
     * An answer of the API, independent of JAX-RS (so the component tests run without a JAX-RS runtime).
     *
     * @param status  HTTP status
     * @param json    body, or {@code null} for 204
     * @param version the item's content version for the {@code ETag} header, or {@code null}
     */
    public record Result(int status, String json, Long version) {

        /** {@code "3"}, or {@code null}. */
        public String etag() {
            return version == null ? null : "\"" + version + "\"";
        }
    }

    private static final Pattern IF_MATCH = Pattern.compile("(?:W/)?\"?([0-9]{1,18})\"?");

    @Inject
    private TodoFacade todos;

    public Result list(List<String> persons, String status) {
        Set<dev.inkboard.todo.domain.PersonRef> owners = new LinkedHashSet<>();
        for (String person : persons) {
            owners.add(owner(person));
        }
        JsonArrayBuilder array = Json.createArrayBuilder();
        todos.items(owners, status(status)).forEach(item -> array.add(TodoJson.item(item)));
        return ok(200, array.build().toString(), null);
    }

    public Result lists(String status) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (TodoFacade.OwnerList list : todos.lists(status(status))) {
            JsonArrayBuilder items = Json.createArrayBuilder();
            list.items().forEach(item -> items.add(TodoJson.item(item)));
            array.add(Json.createObjectBuilder()
                    .add("personId", list.owner().isShared() ? JsonValue.NULL
                            : Json.createValue(Long.toString(list.owner().personId())))
                    .add("open", list.open())
                    .add("done", list.done())
                    .add("items", items));
        }
        return ok(200, array.build().toString(), null);
    }

    public Result create(byte[] body) {
        JsonObject json = JsonRequests.object(body);
        List<String> problems = new ArrayList<>();
        Optional<dev.inkboard.todo.domain.PersonRef> owner = TodoJson.owner(json, problems);
        TodoContent content = TodoJson.content(json, problems);
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        return handle(0, () -> {
            TodoItem created = todos.create(owner.orElse(dev.inkboard.todo.domain.PersonRef.SHARED), content);
            return ok(201, TodoJson.item(created).toString(), created);
        });
    }

    public Result get(String id) {
        long todoId = id(id);
        return handle(todoId, () -> {
            TodoItem item = todos.get(todoId);
            return ok(200, TodoJson.item(item).toString(), item);
        });
    }

    public Result update(String id, String ifMatch, byte[] body) {
        long todoId = id(id);
        JsonObject json = JsonRequests.object(body);
        long expected = expectedVersion(ifMatch, json);
        List<String> problems = new ArrayList<>();
        Optional<dev.inkboard.todo.domain.PersonRef> owner = TodoJson.owner(json, problems);
        TodoContent content = TodoJson.content(json, problems);
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        return handle(todoId, () -> {
            TodoItem updated = todos.update(todoId, expected, content, owner.orElse(null));
            return ok(200, TodoJson.item(updated).toString(), updated);
        });
    }

    public Result done(String id, String ifMatch, byte[] body) {
        long todoId = id(id);
        JsonObject json = JsonRequests.object(body);
        long expected = expectedVersion(ifMatch, json);
        Boolean done = JsonRequests.bool(json, "done");
        if (done == null) {
            throw ApiError.invalid("done: required, true or false");
        }
        return handle(todoId, () -> {
            TodoItem item = todos.setDone(todoId, expected, done);
            return ok(200, TodoJson.item(item).toString(), item);
        });
    }

    public Result position(String id, String ifMatch, byte[] body) {
        long todoId = id(id);
        JsonObject json = JsonRequests.object(body);
        long expected = expectedVersion(ifMatch, json);
        TodoMove move = TodoJson.move(json);
        if (move.anchorId() != null && move.anchorId() == todoId) {
            throw ApiError.invalid("anchorId: an item cannot be moved relative to itself");
        }
        return handle(todoId, () -> {
            TodoFacade.Moved moved = todos.move(todoId, expected, move);
            JsonArrayBuilder items = Json.createArrayBuilder();
            moved.list().forEach(item -> items.add(TodoJson.item(item)));
            JsonObjectBuilder result = Json.createObjectBuilder().add("item", TodoJson.item(moved.item())).add("items", items);
            return ok(200, result.build().toString(), moved.item());
        });
    }

    public Result delete(String id, String ifMatch) {
        return delete(id, ifMatch, null);
    }

    /**
     * Deletes an item; the version comes from {@code If-Match} or, if that is absent, from the query parameter
     * {@code version} (a non-negative integer).
     */
    public Result delete(String id, String ifMatch, String version) {
        long todoId = id(id);
        long expected;
        if ((ifMatch == null || ifMatch.isBlank()) && version != null) {
            expected = queryVersion(version);
        } else {
            expected = expectedVersion(ifMatch, null);
        }
        return handle(todoId, () -> {
            todos.delete(todoId, expected);
            return new Result(204, null, null);
        });
    }

    /**
     * Runs a use case; a stale version or a concurrent change becomes 409 with the current item, the
     * domain's validation and not-found errors become 400 / 404.
     */
    private Result handle(long id, Supplier<Result> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            Throwable cause = e;
            while (cause instanceof TransactionalException && cause.getCause() != null) {
                cause = cause.getCause();
            }
            if (cause instanceof TodoConflictException conflict) {
                return conflict(id, conflict);
            }
            if (cause instanceof TodoNotFoundException) {
                throw ApiError.notFound("To-do");
            }
            if (cause instanceof UnknownPersonException) {
                // the foreign key refused the owner: the person was deleted meanwhile
                throw ApiError.unknownPerson("personId");
            }
            if (cause instanceof IllegalArgumentException invalid && !(cause instanceof NumberFormatException)) {
                // "personId: no such person" names its field; other domain messages go under ""
                throw ApiError.invalid(invalid.getMessage() == null ? "invalid" : invalid.getMessage());
            }
            throw e;
        }
    }

    private Result conflict(long id, TodoConflictException conflict) {
        // after the rollback: the stored state now, so the client can show it
        Optional<TodoItem> current = conflict.current().isPresent() && id != 0 ? conflict.current() : Optional.empty();
        if (current.isEmpty() && id != 0) {
            try {
                current = todos.find(id);
            } catch (RuntimeException e) {
                current = Optional.empty();
            }
        }
        JsonObjectBuilder body = Json.createObjectBuilder()
                .add("code", "conflict")
                .add("message", "The to-do was changed or deleted elsewhere")
                .add("current", current.map(item -> (JsonValue) TodoJson.item(item)).orElse(JsonValue.NULL));
        return new Result(409, body.build().toString(), current.map(TodoItem::version).orElse(null));
    }

    /** The content version from {@code If-Match}, else from {@code version} in the body; 428 if neither. */
    static long expectedVersion(String ifMatch, JsonObject body) {
        if (ifMatch != null && !ifMatch.isBlank()) {
            Matcher matcher = IF_MATCH.matcher(ifMatch.strip());
            if (!matcher.matches()) {
                throw ApiError.invalid("If-Match: must be the to-do's version, e.g. \"3\"");
            }
            return Long.parseLong(matcher.group(1));
        }
        if (body != null && body.get("version") instanceof JsonNumber number && number.isIntegral()
                && number.bigDecimalValue().signum() >= 0) {
            try {
                return number.bigDecimalValue().longValueExact();
            } catch (ArithmeticException e) {
                throw ApiError.invalid("version: must be the to-do's version");
            }
        }
        if (body != null && body.containsKey("version")) {
            throw ApiError.invalid("version: must be the to-do's version");
        }
        throw new ApiError(428, "precondition_required",
                "Send the version of the to-do in If-Match (changes of other phones are not overwritten)", List.of());
    }

    /** The {@code version} query parameter: a non-negative integer (at most 18 digits), else 400. */
    static long queryVersion(String text) {
        String value = text.strip();
        if (!value.matches("[0-9]{1,18}")) {
            throw ApiError.invalid("version: must be the to-do's version");
        }
        return Long.parseLong(value);
    }

    private static TodoFacade.Status status(String text) {
        if (text == null || text.isBlank()) {
            return TodoFacade.Status.ALL;
        }
        try {
            return TodoFacade.Status.valueOf(text.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiError.invalid("status: must be open, done or all");
        }
    }

    private static dev.inkboard.todo.domain.PersonRef owner(String text) {
        if ("shared".equals(text)) {
            return dev.inkboard.todo.domain.PersonRef.SHARED;
        }
        return PersonRef.parseId(text).map(ref -> dev.inkboard.todo.domain.PersonRef.person(ref.id()))
                .orElseThrow(() -> ApiError.invalid("person: must be a person id or shared"));
    }

    private static long id(String text) {
        if (!PersonRef.isValidId(text)) {
            throw ApiError.notFound("To-do");
        }
        return Long.parseLong(text);
    }

    private static Result ok(int status, String json, TodoItem item) {
        return new Result(status, json, item == null ? null : item.version());
    }
}
