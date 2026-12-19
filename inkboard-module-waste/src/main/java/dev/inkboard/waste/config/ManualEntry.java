package dev.inkboard.waste.config;

import dev.inkboard.waste.type.WasteType;
import java.time.LocalDate;

/**
 * A pickup entered by hand.
 *
 * @param note optional text (for {@link WasteType#OTHER} the label shown; otherwise only in the web UI), or {@code null}
 */
public record ManualEntry(long id, LocalDate date, WasteType type, String note) {
}
