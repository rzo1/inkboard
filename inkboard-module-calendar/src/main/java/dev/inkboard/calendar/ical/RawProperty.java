package dev.inkboard.calendar.ical;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * One content line as read, before any value interpretation. A broken value can therefore never
 * break parsing; it only fails when the expander interprets it.
 *
 * @param name   upper case
 * @param params upper-case parameter names, values without surrounding quotes
 * @param value  raw value (still escaped for TEXT values)
 */
public record RawProperty(String name, Map<String, String> params, String value) {

    public RawProperty {
        name = Objects.requireNonNull(name, "name").toUpperCase(Locale.ROOT);
        params = Map.copyOf(params == null ? Map.of() : params);
        value = value == null ? "" : value;
    }

    /** Parameter value by (case-insensitive) name, or {@code null}. */
    public String param(String paramName) {
        return params.get(paramName.toUpperCase(Locale.ROOT));
    }
}
