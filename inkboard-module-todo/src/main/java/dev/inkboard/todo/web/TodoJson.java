package dev.inkboard.todo.web;

import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.JsonRequests;
import dev.inkboard.todo.domain.DueDate;
import dev.inkboard.todo.domain.Priority;
import dev.inkboard.todo.domain.TodoContent;
import dev.inkboard.todo.domain.TodoItem;
import dev.inkboard.todo.domain.TodoMove;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * JSON shapes of the TODO API.
 *
 * <pre>
 * Todo = {id: "5", personId: "1" | null, title, notes: string | null,
 *         due: {date: "2026-12-10", time: "18:00" | null} | null, priority: "normal" | "high",
 *         done, doneAt: ISO instant | null, createdAt: ISO instant, version}
 * TodoInput = {personId?: "1" | null, title, notes?, due?: {date, time?} | null, priority?}
 * </pre>
 * {@code version} is the content version that clients send back in {@code If-Match}.
 */
final class TodoJson {

    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern TIME = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");
    private static final LocalDate MIN_DATE = LocalDate.of(2000, 1, 1);
    private static final LocalDate MAX_DATE = LocalDate.of(2199, 12, 31);

    private TodoJson() {
    }

    static JsonObject item(TodoItem item) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", Long.toString(item.id()))
                .add("personId", item.owner().isShared() ? JsonValue.NULL : Json.createValue(Long.toString(item.owner().personId())))
                .add("title", item.title())
                .add("notes", item.notes() == null ? JsonValue.NULL : Json.createValue(item.notes()));
        DueDate due = item.due();
        if (due == null) {
            json.add("due", JsonValue.NULL);
        } else {
            json.add("due", Json.createObjectBuilder().add("date", due.date().toString())
                    .add("time", due.time() == null ? JsonValue.NULL : Json.createValue(hhmm(due.time()))));
        }
        return json.add("priority", item.priority().name().toLowerCase(Locale.ROOT))
                .add("done", item.done())
                .add("doneAt", item.doneAt() == null ? JsonValue.NULL : Json.createValue(item.doneAt().toString()))
                .add("createdAt", item.createdAt().toString())
                .add("version", item.version())
                .build();
    }

    private static String hhmm(LocalTime time) {
        return String.format(Locale.ROOT, "%02d:%02d", time.getHour(), time.getMinute());
    }

    /** The owner of a request body: {@code personId} as an id string or {@code null} (shared). */
    static Optional<dev.inkboard.todo.domain.PersonRef> owner(JsonObject json, List<String> problems) {
        if (!json.containsKey("personId")) {
            return Optional.empty();
        }
        JsonValue value = json.get("personId");
        if (value == JsonValue.NULL) {
            return Optional.of(dev.inkboard.todo.domain.PersonRef.SHARED);
        }
        if (value instanceof JsonString text) {
            Optional<PersonRef> ref = PersonRef.parseId(text.getString());
            if (ref.isPresent()) {
                return Optional.of(dev.inkboard.todo.domain.PersonRef.person(ref.get().id()));
            }
        }
        problems.add("personId: must be a person id or null (shared)");
        return Optional.empty();
    }

    /** Title, notes, due date and priority of a create or edit body (absent optional members: none). */
    static TodoContent content(JsonObject json, List<String> problems) {
        String title = textMember(json, "title", problems);
        String notes = textMember(json, "notes", problems);
        DueDate due = due(json.get("due"), problems);
        Priority priority = priority(json.get("priority"), problems);
        if (title == null) {
            if (problems.stream().noneMatch(p -> p.startsWith("title:"))) {
                problems.add("title: required");
            }
        } else {
            try {
                TodoContent.of(title);
            } catch (IllegalArgumentException e) {
                problems.add("title: " + problem(e));
            }
        }
        if (notes != null) {
            try {
                new TodoContent("x", notes, null, null);
            } catch (IllegalArgumentException e) {
                problems.add("notes: " + problem(e));
            }
        }
        if (!problems.isEmpty()) {
            return null;
        }
        return new TodoContent(title, notes, due, priority);
    }

    /** "todo title must not be empty" → "must not be empty". */
    private static String problem(IllegalArgumentException e) {
        String message = e.getMessage() == null ? "invalid" : e.getMessage();
        return message.replaceFirst("^todo (title|notes) ", "");
    }

    private static String textMember(JsonObject json, String key, List<String> problems) {
        try {
            return JsonRequests.string(json, key);
        } catch (ApiError e) {
            problems.addAll(e.details());
            return null;
        }
    }

    private static DueDate due(JsonValue value, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (!(value instanceof JsonObject object)) {
            problems.add("due: must be an object {date, time} or null");
            return null;
        }
        LocalDate date = null;
        JsonValue dateValue = object.get("date");
        if (dateValue instanceof JsonString text && DATE.matcher(text.getString()).matches()) {
            try {
                date = LocalDate.parse(text.getString());
            } catch (DateTimeParseException e) {
                date = null;
            }
        }
        if (date == null || date.isBefore(MIN_DATE) || date.isAfter(MAX_DATE)) {
            problems.add("due.date: must be a date YYYY-MM-DD between 2000 and 2199");
            return null;
        }
        JsonValue timeValue = object.get("time");
        if (timeValue == null || timeValue == JsonValue.NULL
                || (timeValue instanceof JsonString blank && blank.getString().isEmpty())) {
            return DueDate.on(date);
        }
        if (timeValue instanceof JsonString text && TIME.matcher(text.getString()).matches()) {
            return DueDate.at(date, LocalTime.parse(text.getString()));
        }
        problems.add("due.time: must be a time HH:mm (00:00 to 23:59) or null");
        return null;
    }

    private static Priority priority(JsonValue value, List<String> problems) {
        if (value == null || value == JsonValue.NULL) {
            return Priority.NORMAL;
        }
        if (value instanceof JsonString text) {
            switch (text.getString()) {
                case "normal" -> {
                    return Priority.NORMAL;
                }
                case "high" -> {
                    return Priority.HIGH;
                }
                default -> {
                }
            }
        }
        problems.add("priority: must be normal or high");
        return Priority.NORMAL;
    }

    /** {@code {move: top | bottom | before | after, anchorId?}}. */
    static TodoMove move(JsonObject json) {
        List<String> problems = new ArrayList<>();
        String kind = textMember(json, "move", problems);
        String anchor = textMember(json, "anchorId", problems);
        TodoMove.Kind parsed = null;
        if (kind != null) {
            for (TodoMove.Kind candidate : TodoMove.Kind.values()) {
                if (candidate.name().toLowerCase(Locale.ROOT).equals(kind)) {
                    parsed = candidate;
                }
            }
        }
        if (parsed == null) {
            problems.add("move: must be top, bottom, before or after");
        }
        Long anchorId = null;
        if (anchor != null) {
            if (PersonRef.isValidId(anchor)) {
                anchorId = Long.parseLong(anchor);
            } else {
                problems.add("anchorId: must be a todo id");
            }
        }
        if (parsed != null && problems.isEmpty()) {
            boolean needsAnchor = parsed == TodoMove.Kind.BEFORE || parsed == TodoMove.Kind.AFTER;
            if (needsAnchor && anchorId == null) {
                problems.add("anchorId: required for " + kind);
            } else if (!needsAnchor && anchorId != null) {
                problems.add("anchorId: not allowed for " + kind);
            }
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        return new TodoMove(parsed, anchorId);
    }
}
