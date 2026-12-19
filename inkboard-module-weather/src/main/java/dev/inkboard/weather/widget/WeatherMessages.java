package dev.inkboard.weather.widget;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.i18n.Messages;
import java.util.Locale;

/** Message catalog of the weather module ({@code dev/inkboard/weather/messages_<lang>.properties}). */
public final class WeatherMessages {

    private static final Messages MESSAGES =
            Messages.load("dev/inkboard/weather/messages", WeatherMessages.class.getClassLoader());

    private WeatherMessages() {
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
