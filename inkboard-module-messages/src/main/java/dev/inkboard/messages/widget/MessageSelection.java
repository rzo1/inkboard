package dev.inkboard.messages.widget;

import dev.inkboard.messages.store.Message;
import dev.inkboard.messages.widget.MessageWidgetConfig.Mode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * Which message a widget shows. Pure functions: same messages, configuration, instant and counter
 * give the same message.
 */
public final class MessageSelection {

    private MessageSelection() {
    }

    /**
     * The messages the widget may show now, in rotation order (oldest first): enabled, non-blank,
     * schedule active at {@code now} in {@code zone}, selected by the configuration and matching its
     * person filter.
     */
    public static List<Message> eligible(List<Message> messages, MessageWidgetConfig config, Instant now, ZoneId zone) {
        return messages.stream()
                .filter(Message::enabled)
                .filter(message -> !message.content().isBlank())
                .filter(message -> selected(message, config))
                .filter(message -> forPersons(message, config))
                .filter(message -> message.schedule().activeAt(now, zone))
                .toList();
    }

    /**
     * The person filter: a message without addressees is for everybody ({@code includeEveryone}); one
     * with addressees matches if one of them is selected, or any person when none is selected.
     */
    static boolean forPersons(Message message, MessageWidgetConfig config) {
        if (message.addressees().isEmpty()) {
            return config.includeEveryone();
        }
        return config.persons().isEmpty() || message.addressees().stream().anyMatch(config.persons()::contains);
    }

    static boolean selected(Message message, MessageWidgetConfig config) {
        return switch (config.mode()) {
            case ALL -> true;
            case FIXED -> message.id().equals(config.messageId());
            case TAGS -> config.tags().isEmpty() || message.tags().stream().anyMatch(config.tags()::contains);
        };
    }

    /**
     * One of the eligible messages.
     *
     * @param today   local date of the target (rotation per day and random per day)
     * @param counter number of device fetches so far (rotation per refresh)
     * @param key     stable key of the widget configuration (seed of the random rotation)
     */
    public static Optional<Message> pick(List<Message> eligible, MessageWidgetConfig config, LocalDate today,
            long counter, String key) {
        if (eligible.isEmpty()) {
            return Optional.empty();
        }
        int n = eligible.size();
        if (config.mode() == Mode.FIXED || n == 1) {
            return Optional.of(eligible.getFirst());
        }
        long index = switch (config.rotation()) {
            case DAY -> today.toEpochDay();
            case REFRESH -> counter;
            case RANDOM -> mix(today.toEpochDay() * 0x9E3779B97F4A7C15L + key.hashCode());
        };
        return Optional.of(eligible.get((int) Math.floorMod(index, (long) n)));
    }

    /** SplitMix64 finalizer: a fixed, well-spread function of its input (no JVM-dependent random). */
    static long mix(long value) {
        long z = value;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
