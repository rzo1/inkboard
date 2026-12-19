package dev.inkboard.calendar.ical;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** A component (VEVENT, VTIMEZONE, STANDARD, ...) with its raw properties and sub-components. */
public record RawComponent(String name, List<RawProperty> properties, List<RawComponent> children) {

    public RawComponent {
        name = Objects.requireNonNull(name, "name").toUpperCase(Locale.ROOT);
        properties = List.copyOf(properties == null ? List.of() : properties);
        children = List.copyOf(children == null ? List.of() : children);
    }

    /** First property with that name, or {@code null}. */
    public RawProperty first(String propertyName) {
        String upper = propertyName.toUpperCase(Locale.ROOT);
        for (RawProperty p : properties) {
            if (p.name().equals(upper)) {
                return p;
            }
        }
        return null;
    }

    /** All properties with that name, in document order. */
    public List<RawProperty> all(String propertyName) {
        String upper = propertyName.toUpperCase(Locale.ROOT);
        return properties.stream().filter(p -> p.name().equals(upper)).toList();
    }

    /** Raw value of the first property with that name, or {@code ""}. */
    public String value(String propertyName) {
        RawProperty p = first(propertyName);
        return p == null ? "" : p.value();
    }

    /** Serializes the component back to iCalendar text (CRLF, unfolded lines). */
    public String toIcs() {
        StringBuilder out = new StringBuilder();
        appendTo(out);
        return out.toString();
    }

    private void appendTo(StringBuilder out) {
        out.append("BEGIN:").append(name).append("\r\n");
        for (RawProperty p : properties) {
            out.append(p.name());
            for (Map.Entry<String, String> param : p.params().entrySet()) {
                out.append(';').append(param.getKey()).append('=').append(quoteIfNeeded(param.getValue()));
            }
            out.append(':').append(p.value()).append("\r\n");
        }
        for (RawComponent child : children) {
            child.appendTo(out);
        }
        out.append("END:").append(name).append("\r\n");
    }

    private static String quoteIfNeeded(String value) {
        if (value.indexOf(':') >= 0 || value.indexOf(';') >= 0 || value.indexOf(',') >= 0) {
            return '"' + value.replace("\"", "") + '"';
        }
        return value;
    }

    @Override
    public String toString() {
        return "RawComponent[" + name + " " + properties.stream().map(RawProperty::name)
                .collect(Collectors.joining(",")) + " +" + children.size() + "]";
    }
}
