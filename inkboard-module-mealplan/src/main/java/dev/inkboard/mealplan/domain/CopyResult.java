package dev.inkboard.mealplan.domain;

import java.util.List;

/**
 * Outcome of copying one week onto another. Every source entry ends up in exactly one list.
 *
 * @param copied           written into a free day/slot of the target week
 * @param overwritten      replaced a different target entry ({@link ConflictPolicy#OVERWRITE})
 * @param skippedConflicts target entry kept ({@link ConflictPolicy#SKIP_EXISTING})
 * @param unchanged        target already had the same text and notes; nothing written
 * @param skippedInactive  source entries in inactive or unknown slots; not copied
 */
public record CopyResult(
        IsoWeek source,
        IsoWeek target,
        List<MealEntry> copied,
        List<MealConflict> overwritten,
        List<MealConflict> skippedConflicts,
        List<MealEntry> unchanged,
        List<MealEntry> skippedInactive) {

    public CopyResult {
        copied = List.copyOf(copied);
        overwritten = List.copyOf(overwritten);
        skippedConflicts = List.copyOf(skippedConflicts);
        unchanged = List.copyOf(unchanged);
        skippedInactive = List.copyOf(skippedInactive);
    }

    /** Number of entries written to the repository. */
    public int written() {
        return copied.size() + overwritten.size();
    }
}
