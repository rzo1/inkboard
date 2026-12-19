package dev.inkboard.spi;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** A short text in the supported languages (German is the default, English the alternative). */
public final class LocalizedText {

    /** Language used when a text is not available in the requested one. */
    public static final String DEFAULT_LANGUAGE = "de";

    private final Map<String, String> byLanguage;

    private LocalizedText(Map<String, String> byLanguage) {
        if (byLanguage.isEmpty()) {
            throw new IllegalArgumentException("A localized text needs at least one language");
        }
        this.byLanguage = Collections.unmodifiableMap(new LinkedHashMap<>(byLanguage));
    }

    public static LocalizedText of(String german, String english) {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("de", Objects.requireNonNull(german, "german"));
        map.put("en", Objects.requireNonNull(english, "english"));
        return new LocalizedText(map);
    }

    /** The same text in every language (names, units). */
    public static LocalizedText same(String text) {
        return of(text, text);
    }

    /** @param byLanguage ISO 639 language code to text */
    public static LocalizedText of(Map<String, String> byLanguage) {
        Map<String, String> map = new LinkedHashMap<>();
        byLanguage.forEach((language, text) -> map.put(language.toLowerCase(Locale.ROOT),
                Objects.requireNonNull(text, "text")));
        return new LocalizedText(map);
    }

    /** The text for the language of {@code locale}; falls back to German, then to any language. */
    public String get(Locale locale) {
        String text = locale == null ? null : byLanguage.get(locale.getLanguage());
        if (text == null) {
            text = byLanguage.get(DEFAULT_LANGUAGE);
        }
        return text != null ? text : byLanguage.values().iterator().next();
    }

    public Map<String, String> asMap() {
        return byLanguage;
    }

    /** {@code {"de": "...", "en": "..."}} */
    public JsonObject toJson() {
        JsonObjectBuilder json = Json.createObjectBuilder();
        byLanguage.forEach(json::add);
        return json.build();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof LocalizedText text && byLanguage.equals(text.byLanguage);
    }

    @Override
    public int hashCode() {
        return byLanguage.hashCode();
    }

    @Override
    public String toString() {
        return byLanguage.toString();
    }
}
