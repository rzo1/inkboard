package dev.inkboard.waste.ical;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * One content line of an event as the ical4j lexer delivered it: name (upper case), parameters (upper-case names,
 * values without quotes), raw value (not unescaped).
 */
public record RawProperty(String name, Map<String, String> params, String value) {

    public RawProperty {
        Objects.requireNonNull(name, "name");
        name = name.toUpperCase(Locale.ROOT);
        params = Map.copyOf(params);
        value = value == null ? "" : value;
    }

    /** A parameter value or {@code null}. */
    public String param(String key) {
        return params.get(key.toUpperCase(Locale.ROOT));
    }
}
