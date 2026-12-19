package dev.inkboard.weather.warnings;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.i18n.Messages;
import java.util.Locale;

/** Message catalog of the warnings ({@code dev/inkboard/weather/warnings_<lang>.properties}). */
public final class WarningsMessages {

    private static final Messages MESSAGES =
            Messages.load("dev/inkboard/weather/warnings", WarningsMessages.class.getClassLoader());

    private WarningsMessages() {
    }

    public static String get(Locale locale, String key, Object... args) {
        return MESSAGES.get(locale, key, args);
    }

    public static LocalizedText text(String key) {
        return MESSAGES.text(key);
    }

    public static boolean contains(String key) {
        return MESSAGES.contains(key);
    }
}
