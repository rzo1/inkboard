package dev.inkboard.todo.domain;

import java.util.Comparator;
import java.util.OptionalLong;

/**
 * Opaque reference to the owner of a todo: a person (by the core's person id) or the shared household
 * list. Persons are a core concept (M2); this module only stores the reference and never looks the
 * person up. The integration maps it to the SPI's person type and to a nullable {@code person_id}
 * column ({@code NULL} = shared).
 *
 * @param personId the person's id, or {@code null} for {@link #SHARED}
 */
public record PersonRef(Long personId) {

    public static final PersonRef SHARED = new PersonRef(null);

    private static final String SHARED_KEY = "shared";
    private static final String PERSON_PREFIX = "person:";

    /** Persons by id, the shared list last. */
    public static final Comparator<PersonRef> ORDER = Comparator.comparing(PersonRef::personId,
            Comparator.nullsLast(Comparator.naturalOrder()));

    public PersonRef {
        if (personId != null && personId <= 0) {
            throw new IllegalArgumentException("person id must be positive: " + personId);
        }
    }

    public static PersonRef person(long id) {
        return new PersonRef(id);
    }

    public static PersonRef ofNullable(Long personId) {
        return personId == null ? SHARED : new PersonRef(personId);
    }

    public boolean isShared() {
        return personId == null;
    }

    public OptionalLong id() {
        return personId == null ? OptionalLong.empty() : OptionalLong.of(personId);
    }

    /** {@code "shared"} or {@code "person:<id>"}; inverse of {@link #parse}. Usable in URLs and JSON. */
    public String key() {
        return isShared() ? SHARED_KEY : PERSON_PREFIX + personId;
    }

    /** Parses {@code "shared"}, {@code "person:12"} or a bare {@code "12"}. */
    public static PersonRef parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("person reference must not be null");
        }
        String s = text.strip();
        if (SHARED_KEY.equalsIgnoreCase(s)) {
            return SHARED;
        }
        String digits = s.startsWith(PERSON_PREFIX) ? s.substring(PERSON_PREFIX.length()) : s;
        try {
            return person(Long.parseLong(digits));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a person reference: " + text, e);
        }
    }

    @Override
    public String toString() {
        return key();
    }
}
