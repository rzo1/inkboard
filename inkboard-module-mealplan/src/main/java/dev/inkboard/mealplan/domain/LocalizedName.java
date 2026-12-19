package dev.inkboard.mealplan.domain;

import dev.inkboard.spi.text.TextSanitizer;
import java.util.Locale;
import java.util.Objects;

/**
 * A name in German (default, required) and English (optional, falls back to German).
 *
 * <p>Kept module-local (the domain uses only the SPI's {@code TextSanitizer}); the integration maps it to
 * the SPI's localized text type.
 */
public record LocalizedName(String de, String en) {

    public static final int MAX_LENGTH = 40;

    public LocalizedName {
        de = TextSanitizer.singleLine(Objects.requireNonNull(de, "de"), "German name", MAX_LENGTH);
        String english = TextSanitizer.multiLineOptional(en, "English name", MAX_LENGTH);
        en = english == null ? de : TextSanitizer.singleLine(english, "English name", MAX_LENGTH);
    }

    public static LocalizedName of(String de, String en) {
        return new LocalizedName(de, en);
    }

    /** English for an English locale, German for everything else (German is the default UI language). */
    public String in(Locale locale) {
        return locale != null && "en".equals(locale.getLanguage()) ? en : de;
    }
}
