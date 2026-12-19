package dev.inkboard.transit.widget;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.i18n.Messages;
import java.util.Locale;

/** Texts of the transit widget ({@code dev/inkboard/transit/messages_*.properties}). */
public final class TransitMessages {

    private static final Messages MESSAGES =
            Messages.load("dev/inkboard/transit/messages", TransitMessages.class.getClassLoader());

    private TransitMessages() {
    }

    public static LocalizedText text(String key) {
        return MESSAGES.text(key);
    }

    public static String get(Locale locale, String key, Object... args) {
        return MESSAGES.get(locale, key, args);
    }
}
