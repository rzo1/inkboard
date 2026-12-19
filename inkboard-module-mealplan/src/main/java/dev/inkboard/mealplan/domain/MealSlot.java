package dev.inkboard.mealplan.domain;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A configurable meal slot (column of the week plan), e.g. breakfast.
 *
 * @param id        stable technical key, {@code [a-z][a-z0-9_-]{0,31}}; entries reference it
 * @param name      display name, German and English
 * @param sortOrder position among the slots (ascending)
 * @param active    inactive slots are hidden in new plans, skipped by "copy last week" and by the widget
 */
public record MealSlot(String id, LocalizedName name, int sortOrder, boolean active) {

    public static final String BREAKFAST = "breakfast";
    public static final String LUNCH = "lunch";
    public static final String DINNER = "dinner";

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]{0,31}");

    /** Order in which slots are shown: sort order, then id (deterministic for equal sort orders). */
    public static final Comparator<MealSlot> ORDER =
            Comparator.comparingInt(MealSlot::sortOrder).thenComparing(MealSlot::id);

    public MealSlot {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        if (!isValidId(id)) {
            throw new IllegalArgumentException("invalid slot id '" + id + "', expected [a-z][a-z0-9_-]{0,31}");
        }
    }

    public static boolean isValidId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    /**
     * A valid, unused id derived from a display name: lower case, umlauts spelled out (ä → ae,
     * ß → ss), other accents dropped, every other run of characters becomes {@code -}; prefixed with
     * {@code slot-} if it would not start with a letter; {@code -2}, {@code -3}, ... appended if taken.
     */
    public static String suggestId(String name, java.util.Set<String> taken) {
        String base = TextNormalizer.normalize(name == null ? "" : name)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        if (base.isEmpty() || !Character.isLetter(base.charAt(0))) {
            base = base.isEmpty() ? "slot" : "slot-" + base;
        }
        if (base.length() > 28) {
            base = base.substring(0, 28).replaceAll("-+$", "");
        }
        String id = base;
        for (int n = 2; taken.contains(id); n++) {
            id = base + "-" + n;
        }
        return id;
    }

    /** Frühstück / Mittagessen / Abendessen, all active. */
    public static List<MealSlot> defaults() {
        return List.of(
                new MealSlot(BREAKFAST, LocalizedName.of("Frühstück", "Breakfast"), 10, true),
                new MealSlot(LUNCH, LocalizedName.of("Mittagessen", "Lunch"), 20, true),
                new MealSlot(DINNER, LocalizedName.of("Abendessen", "Dinner"), 30, true));
    }

    public MealSlot withActive(boolean newActive) {
        return new MealSlot(id, name, sortOrder, newActive);
    }

    public MealSlot withSortOrder(int newSortOrder) {
        return new MealSlot(id, name, newSortOrder, active);
    }

    public MealSlot withName(LocalizedName newName) {
        return new MealSlot(id, newName, sortOrder, active);
    }
}
