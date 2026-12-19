package dev.inkboard.waste.widget;

import dev.inkboard.waste.config.WasteConfig;
import dev.inkboard.waste.config.WasteRules;
import dev.inkboard.waste.store.WasteStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.LocalDate;

/** {@link WasteSource} on the module's tables: the cache, manual pickups, rules and type settings. */
@ApplicationScoped
public class DbWasteSource implements WasteSource {

    @Inject
    private WasteStore store;

    @Inject
    private WasteRules rules;

    @Inject
    private WasteConfig config;

    @Override
    public WasteData read(LocalDate from, LocalDate to) {
        var manual = config.entries(from, to);
        boolean anyManual = !manual.isEmpty() || config.anyEntries();
        return new WasteData(store.subscriptions(), store.pickups(from, to), manual, anyManual, rules.rules(),
                config.typeSettings());
    }
}
