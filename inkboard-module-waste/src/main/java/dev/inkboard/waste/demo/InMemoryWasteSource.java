package dev.inkboard.waste.demo;

import dev.inkboard.waste.widget.WasteData;
import dev.inkboard.waste.widget.WasteSource;
import java.time.LocalDate;

/**
 * A {@link WasteSource} over fixed data: the gallery and render tests. Filters pickups and manual entries to the
 * requested days like the database does.
 */
public final class InMemoryWasteSource implements WasteSource {

    private final WasteData data;

    public InMemoryWasteSource(WasteData data) {
        this.data = data;
    }

    @Override
    public WasteData read(LocalDate from, LocalDate to) {
        return new WasteData(data.subscriptions(),
                data.pickups().stream().filter(p -> !p.date().isBefore(from) && !p.date().isAfter(to)).toList(),
                data.manual().stream().filter(e -> !e.date().isBefore(from) && !e.date().isAfter(to)).toList(),
                data.anyManualEntries() || !data.manual().isEmpty(), data.rules(), data.types());
    }
}
