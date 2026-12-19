package dev.inkboard.waste.ical;

import java.util.List;

/** The properties of one VEVENT (without those of nested components such as VALARM), in document order. */
public record RawEvent(List<RawProperty> properties, int line) {

    public RawEvent {
        properties = List.copyOf(properties);
    }

    /** The first property of that name, or {@code null}. */
    public RawProperty first(String name) {
        for (RawProperty property : properties) {
            if (property.name().equals(name)) {
                return property;
            }
        }
        return null;
    }

    /** All properties of that name. */
    public List<RawProperty> all(String name) {
        return properties.stream().filter(property -> property.name().equals(name)).toList();
    }

    /** The UID, or an empty string. */
    public String uid() {
        RawProperty uid = first("UID");
        return uid == null ? "" : uid.value().strip();
    }
}
