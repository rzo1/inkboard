package dev.inkboard.waste.widget;

import dev.inkboard.waste.config.ManualEntry;
import dev.inkboard.waste.config.TypeSetting;
import dev.inkboard.waste.store.StoredPickup;
import dev.inkboard.waste.store.SubscriptionView;
import dev.inkboard.waste.type.WasteRule;
import dev.inkboard.waste.type.WasteType;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Everything the widget (and the preview list of the web UI) needs, read from the database in one go.
 *
 * @param subscriptions    all subscriptions with their fetch state
 * @param pickups          cached pickups of the enabled subscriptions in the requested days
 * @param manual           manual pickups in the requested days
 * @param anyManualEntries whether manual pickups exist at all (also outside the days)
 * @param rules            the keyword rules
 * @param types            display settings per type
 */
public record WasteData(List<SubscriptionView> subscriptions, List<StoredPickup> pickups, List<ManualEntry> manual,
        boolean anyManualEntries, List<WasteRule> rules, Map<WasteType, TypeSetting> types) {

    public WasteData {
        subscriptions = List.copyOf(subscriptions);
        pickups = List.copyOf(pickups);
        manual = List.copyOf(manual);
        rules = List.copyOf(rules);
        Map<WasteType, TypeSetting> complete = new EnumMap<>(WasteType.class);
        for (WasteType type : WasteType.values()) {
            complete.put(type, types.getOrDefault(type, TypeSetting.defaults(type)));
        }
        types = Map.copyOf(complete);
    }

    /** The enabled subscriptions. */
    public List<SubscriptionView> enabled() {
        return subscriptions.stream().filter(SubscriptionView::enabled).toList();
    }
}
