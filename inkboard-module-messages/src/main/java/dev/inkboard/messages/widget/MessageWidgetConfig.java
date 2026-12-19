package dev.inkboard.messages.widget;

import dev.inkboard.messages.doc.Align;
import dev.inkboard.messages.render.RichTextRenderer.VerticalAlign;
import dev.inkboard.spi.person.PersonRef;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The resolved configuration of a {@code messages.message} widget (every key present, see
 * {@link MessageWidget#configSchema()}).
 *
 * @param mode          which messages: all active, one fixed message, or those with one of the tags
 * @param messageId     the fixed message ({@code ""} for none)
 * @param tags          tags for {@link Mode#TAGS}; empty means every message
 * @param rotation      which of several eligible messages is shown
 * @param alignOverride alignment for every paragraph, or {@code null} to keep the message's own
 * @param vertical      placement of the text block
 * @param baseSize      size M before shrinking, in reference pixels (1072 px wide canvas)
 * @param showFallback  show {@code fallbackText} when no message is eligible (otherwise blank)
 * @param fallbackText  plain text
 * @param border        frame around the widget
 * @param persons       person filter: only messages addressed to one of these persons; empty = no filter
 * @param includeEveryone also messages without addressees (for everybody); without a person filter and with
 *                      {@code false}, only messages that have addressees
 * @param showAddressee draw the addressees' person markers next to the message
 */
public record MessageWidgetConfig(Mode mode, String messageId, List<String> tags, Rotation rotation,
        Align alignOverride, VerticalAlign vertical, int baseSize, boolean showFallback, String fallbackText,
        boolean border, List<Long> persons, boolean includeEveryone, boolean showAddressee) {

    public MessageWidgetConfig {
        tags = List.copyOf(tags);
        persons = List.copyOf(persons);
    }

    public enum Mode {
        ALL, FIXED, TAGS
    }

    public enum Rotation {
        /** The same message all day, the next one the next day. */
        DAY,
        /** The next message with every image the device fetches. */
        REFRESH,
        /** A pseudo-random message per day, the same all day (deterministic). */
        RANDOM
    }

    public static MessageWidgetConfig of(JsonObject config) {
        List<String> tags = new ArrayList<>();
        JsonValue tagsValue = config.get("tags");
        if (tagsValue instanceof jakarta.json.JsonArray array) {
            for (JsonValue tag : array) {
                if (tag instanceof JsonString text) {
                    tags.add(text.getString());
                }
            }
        }
        List<Long> persons = new ArrayList<>();
        JsonValue personsValue = config.get("persons");
        if (personsValue instanceof jakarta.json.JsonArray array) {
            for (JsonValue person : array) {
                if (person instanceof JsonString text) {
                    PersonRef.parseId(text.getString()).filter(ref -> !ref.isShared())
                            .ifPresent(ref -> persons.add(ref.id()));
                }
            }
        }
        String align = config.getString("align", "auto");
        return new MessageWidgetConfig(
                Mode.valueOf(config.getString("mode", "all").toUpperCase(Locale.ROOT)),
                config.getString("message", ""),
                tags,
                Rotation.valueOf(config.getString("rotation", "day").toUpperCase(Locale.ROOT)),
                "auto".equals(align) ? null : Align.parse(align).orElse(null),
                "top".equals(config.getString("vertical", "center")) ? VerticalAlign.TOP : VerticalAlign.CENTER,
                switch (config.getString("size", "large")) {
                    case "small" -> 32;
                    case "medium" -> 44;
                    case "xlarge" -> 96;
                    default -> 64;
                },
                "fallback".equals(config.getString("empty", "hide")),
                config.getString("fallbackText", ""),
                config.getBoolean("border", false),
                persons,
                config.getBoolean("includeEveryone", true),
                config.getBoolean("showAddressee", true));
    }
}
