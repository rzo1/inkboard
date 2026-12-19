package dev.inkboard.mealplan.domain;

import dev.inkboard.spi.text.TextSanitizer;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.Objects;

/**
 * One planned meal. There is at most one entry per date and slot ({@link #key()} is the identity);
 * several dishes go into one text ("Nudeln mit Soße, Salat").
 *
 * <p>Text and notes go through {@link TextSanitizer}: the text is one trimmed line with at least one
 * visible character (whitespace runs, including line breaks, become one space); notes keep their line
 * breaks, are trimmed and become {@code null} when blank or invisible. Control characters and unpaired
 * surrogates are rejected.
 */
public record MealEntry(LocalDate date, String slotId, String text, String notes) {

    public static final int MAX_TEXT_LENGTH = 200;
    public static final int MAX_NOTES_LENGTH = 2000;

    /** Date, then slot id. Use {@link MealSlot#ORDER} when slot order matters. */
    public static final Comparator<MealEntry> BY_DATE_AND_SLOT_ID =
            Comparator.comparing(MealEntry::date).thenComparing(MealEntry::slotId);

    public MealEntry {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(slotId, "slotId");
        if (!MealSlot.isValidId(slotId)) {
            throw new IllegalArgumentException("invalid slot id '" + slotId + "'");
        }
        text = normalizeText(text);
        notes = normalizeNotes(notes);
    }

    public static MealEntry of(LocalDate date, String slotId, String text) {
        return new MealEntry(date, slotId, text, null);
    }

    public MealKey key() {
        return new MealKey(date, slotId);
    }

    public MealEntry withDate(LocalDate newDate) {
        return new MealEntry(newDate, slotId, text, notes);
    }

    /** Same text and notes (date and slot are not compared). */
    public boolean sameContentAs(MealEntry other) {
        return other != null && text.equals(other.text) && Objects.equals(notes, other.notes);
    }

    static String normalizeText(String text) {
        return TextSanitizer.singleLine(text, "meal text", MAX_TEXT_LENGTH);
    }

    static String normalizeNotes(String notes) {
        return TextSanitizer.multiLineOptional(notes, "notes", MAX_NOTES_LENGTH);
    }
}
