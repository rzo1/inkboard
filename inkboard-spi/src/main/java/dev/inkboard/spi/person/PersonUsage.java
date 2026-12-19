package dev.inkboard.spi.person;

import dev.inkboard.spi.LocalizedText;
import java.util.Objects;

/**
 * Items of one kind that a person owns in a module, for the deletion dialog.
 *
 * @param moduleId    the module
 * @param what        what the items are, plural, for example "Kalender" / "calendars"
 * @param count       how many
 * @param whenDeleted what happens to them, for example "werden gemeinsam" / "become shared"
 */
public record PersonUsage(String moduleId, LocalizedText what, int count, LocalizedText whenDeleted) {

    public PersonUsage {
        Objects.requireNonNull(moduleId, "moduleId");
        Objects.requireNonNull(what, "what");
        Objects.requireNonNull(whenDeleted, "whenDeleted");
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative");
        }
    }
}
