package dev.inkboard.core.render;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.config.ConfigOption;
import dev.inkboard.spi.i18n.Messages;
import dev.inkboard.spi.render.TextPainter.Align;
import java.util.List;
import java.util.Locale;

/** The message catalog of the core ({@code dev/inkboard/core/messages_*.properties}). */
public final class CoreMessages {

    private static final Messages MESSAGES =
            Messages.load("dev/inkboard/core/messages", CoreMessages.class.getClassLoader());

    private CoreMessages() {
    }

    public static Messages get() {
        return MESSAGES;
    }

    public static String get(Locale locale, String key, Object... args) {
        return MESSAGES.get(locale, key, args);
    }

    public static LocalizedText text(String key) {
        return MESSAGES.text(key);
    }

    /** The options of an "alignment" select field: left, center, right. */
    public static List<ConfigOption> alignOptions() {
        return List.of(new ConfigOption("left", text("align.left")), new ConfigOption("center", text("align.center")),
                new ConfigOption("right", text("align.right")));
    }

    /** The alignment of a value of {@link #alignOptions()}. */
    public static Align align(String value) {
        return switch (value) {
            case "center" -> Align.CENTER;
            case "right" -> Align.RIGHT;
            default -> Align.LEFT;
        };
    }
}
