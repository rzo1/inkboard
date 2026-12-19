package dev.inkboard.spi.person;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Who a module's item belongs to: one person of the household, or nobody in particular
 * ({@link #SHARED}, "shared / household").
 *
 * <p>Persons are identified by their numeric id ({@link Person#id()}). Modules store the id in a
 * nullable {@code BIGINT} column; {@code NULL} means shared. In JSON (admin API, widget configuration)
 * a person is the id as a string ({@code "2"}) and shared is {@code null}.
 *
 * @param id the person's id, or {@code null} for {@link #SHARED}
 */
public record PersonRef(Long id) {

    /** Shared by the household; belongs to no single person. */
    public static final PersonRef SHARED = new PersonRef(null);

    /** Wire form of a person id: a positive decimal number without sign or leading zeros. */
    private static final Pattern ID = Pattern.compile("[1-9][0-9]{0,17}");

    public PersonRef {
        if (id != null && id <= 0) {
            throw new IllegalArgumentException("Person ids are positive: " + id);
        }
    }

    public static PersonRef of(long id) {
        return new PersonRef(id);
    }

    /** {@code null} gives {@link #SHARED}. */
    public static PersonRef ofNullable(Long id) {
        return id == null ? SHARED : new PersonRef(id);
    }

    public boolean isShared() {
        return id == null;
    }

    /** Stable text key: {@code person:<id>} or {@code shared}. */
    public String key() {
        return id == null ? "shared" : "person:" + id;
    }

    /** Parses {@link #key()}. */
    public static PersonRef parseKey(String key) {
        Objects.requireNonNull(key, "key");
        if (key.equals("shared")) {
            return SHARED;
        }
        if (key.startsWith("person:")) {
            return parseId(key.substring("person:".length()))
                    .orElseThrow(() -> new IllegalArgumentException("Invalid person key"));
        }
        throw new IllegalArgumentException("Invalid person key");
    }

    /**
     * Parses the wire form of a person id ({@code "2"}).
     *
     * @return empty if the text is not a valid id
     */
    public static Optional<PersonRef> parseId(String text) {
        if (text == null || !ID.matcher(text).matches()) {
            return Optional.empty();
        }
        return Optional.of(new PersonRef(Long.parseLong(text)));
    }

    /** True if the text is a valid wire form of a person id. */
    public static boolean isValidId(String text) {
        return text != null && ID.matcher(text).matches();
    }

    @Override
    public String toString() {
        return key();
    }
}
