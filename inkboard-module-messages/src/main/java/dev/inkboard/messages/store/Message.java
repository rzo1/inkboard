package dev.inkboard.messages.store;

import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.schedule.Schedule;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A stored message (immutable snapshot).
 *
 * @param id         UUID
 * @param title      internal title (list, widget configuration), never rendered
 * @param content    the rich text
 * @param enabled    shown at all
 * @param tags       normalized tags (see {@link Tags})
 * @param addressees ids of the addressee persons, ascending and distinct; empty = for everybody
 * @param schedule   when it may be shown
 * @param version    optimistic lock, increases with every change
 */
public record Message(String id, String title, RichDocument content, boolean enabled, List<String> tags,
        List<Long> addressees, Schedule schedule, int version, Instant created, Instant updated) {

    public Message {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(content, "content");
        tags = List.copyOf(tags);
        addressees = normalize(addressees);
        Objects.requireNonNull(schedule, "schedule");
    }

    /** A message for everybody (no addressees). */
    public Message(String id, String title, RichDocument content, boolean enabled, List<String> tags,
            Schedule schedule, int version, Instant created, Instant updated) {
        this(id, title, content, enabled, tags, List.of(), schedule, version, created, updated);
    }

    /** What a client sends to create or change a message (already validated). */
    public record Data(String title, RichDocument content, boolean enabled, List<String> tags,
            List<Long> addressees, Schedule schedule) {

        public Data {
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(content, "content");
            tags = List.copyOf(tags);
            addressees = normalize(addressees);
            Objects.requireNonNull(schedule, "schedule");
        }

        /** Data of a message for everybody (no addressees). */
        public Data(String title, RichDocument content, boolean enabled, List<String> tags, Schedule schedule) {
            this(title, content, enabled, tags, List.of(), schedule);
        }
    }

    static List<Long> normalize(List<Long> ids) {
        return ids == null ? List.of() : ids.stream().map(Objects::requireNonNull).distinct().sorted().toList();
    }
}
