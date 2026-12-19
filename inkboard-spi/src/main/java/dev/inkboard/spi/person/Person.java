package dev.inkboard.spi.person;

import java.util.Objects;

/**
 * A member of the household, as modules and widgets see it. Persons are managed by the core (admin
 * API {@code /api/admin/persons}); modules only refer to them by id ({@link PersonRef}).
 *
 * @param id         stable numeric id
 * @param name       display name, for example "Anna"
 * @param shortLabel 1 to 3 characters drawn inside the marker, for example "AN"
 * @param marker     gray tone and style of the person's marker
 * @param sortOrder  position in lists (ascending)
 * @param active     inactive persons are kept (their items stay theirs) but not offered in pickers
 */
public record Person(long id, String name, String shortLabel, PersonMarker marker, int sortOrder, boolean active) {

    /** Longest short label in code points. */
    public static final int MAX_SHORT_LABEL = 3;
    /** Longest name in code points. */
    public static final int MAX_NAME = 100;

    public Person {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(shortLabel, "shortLabel");
        Objects.requireNonNull(marker, "marker");
        if (id <= 0) {
            throw new IllegalArgumentException("Person ids are positive");
        }
    }

    public PersonRef ref() {
        return PersonRef.of(id);
    }
}
