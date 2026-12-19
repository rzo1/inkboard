package dev.inkboard.spi.person;

import java.util.Optional;

/** What happens to a deleted person's items in modules where both choices make sense. */
public enum PersonDeletionPolicy {

    /** The items stay and belong to the household ({@link PersonRef#SHARED}). The default. */
    MOVE_TO_SHARED("shared"),
    /** The items are deleted together with the person. */
    DELETE_ITEMS("delete");

    private final String wireName;

    PersonDeletionPolicy(String wireName) {
        this.wireName = wireName;
    }

    /** Value of the {@code items} query parameter: {@code shared} or {@code delete}. */
    public String wireName() {
        return wireName;
    }

    public static Optional<PersonDeletionPolicy> parse(String text) {
        for (PersonDeletionPolicy policy : values()) {
            if (policy.wireName.equals(text)) {
                return Optional.of(policy);
            }
        }
        return Optional.empty();
    }
}
