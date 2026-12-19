package dev.inkboard.waste.widget;

import dev.inkboard.waste.config.ManualEntry;
import dev.inkboard.waste.config.TypeSetting;
import dev.inkboard.waste.store.StoredPickup;
import dev.inkboard.waste.type.WasteClassifier;
import dev.inkboard.waste.type.WasteType;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Groups pickups by day: the cached pickups classified with the keyword rules, plus the manual pickups, filtered by
 * type (hidden types never), one entry per type and label and day. Used by the widget and the web UI's preview list,
 * so both show the same.
 */
public final class UpcomingPickups {

    /**
     * One pickup of a day: the type, its label in the requested language, and whether it is put out on the kerb
     * (a {@linkplain WasteType#kerbside() kerbside type} and not a {@linkplain WasteClassifier#isDropOff drop-off
     * point or opening day}). Only {@code putOut} items raise the "put it out" banner.
     *
     * @param shortLabel the whole shorter form for narrow widgets ("Gelb" for "Gelber Sack", {@link
     *                   WasteType#shortLabel}); the label itself for an own label (raw summary, custom name)
     */
    public record Item(WasteType type, String label, boolean putOut, String shortLabel) {

        public Item {
            putOut = putOut && type.kerbside();
            shortLabel = shortLabel == null || shortLabel.isBlank() ? label : shortLabel;
        }

        /** An item without a shorter form. */
        public Item(WasteType type, String label, boolean putOut) {
            this(type, label, putOut, null);
        }

        /** An item put out exactly when its type is a kerbside type. */
        public Item(WasteType type, String label) {
            this(type, label, true);
        }

        /** Whether {@link #shortLabel} is shorter than the label (the built-in name of a type). */
        public boolean hasShortForm() {
            return !shortLabel.equals(label);
        }
    }

    /** The items of one day, in type order. */
    public record Day(LocalDate date, List<Item> items) {

        public Day {
            items = List.copyOf(items);
        }

        /** The labels joined: "Gelber Sack, Papier". */
        public String labels() {
            return String.join(", ", items.stream().map(Item::label).toList());
        }

        /** The short labels joined: "Gelb, Papier". */
        public String shortLabels() {
            return String.join(", ", items.stream().map(Item::shortLabel).toList());
        }
    }

    private static final Comparator<Item> ORDER = Comparator.comparing(Item::type).thenComparing(Item::label)
            .thenComparing(Item::putOut);

    /** Same type and label on the same day: one entry, put out if any of its events is put out. */
    private record Key(WasteType type, String label) {
    }

    private UpcomingPickups() {
    }

    /**
     * @param from   first day (inclusive)
     * @param to     last day (inclusive)
     * @param filter the types to show; empty = all
     */
    public static List<Day> days(WasteData data, LocalDate from, LocalDate to, Set<WasteType> filter, Locale locale) {
        WasteClassifier classifier = new WasteClassifier(data.rules());
        Map<LocalDate, Map<Key, Boolean>> byDay = new TreeMap<>();
        Map<String, Set<WasteType>> classified = new java.util.HashMap<>();
        Map<String, Boolean> dropOff = new java.util.HashMap<>();
        for (StoredPickup pickup : data.pickups()) {
            if (pickup.date().isBefore(from) || pickup.date().isAfter(to)) {
                continue;
            }
            Set<WasteType> types = classified.computeIfAbsent(pickup.summary(), classifier::types);
            boolean putOut = !dropOff.computeIfAbsent(pickup.summary(), classifier::dropOff);
            for (WasteType type : types) {
                String label = type == WasteType.OTHER && !pickup.summary().isBlank() ? pickup.summary() : null;
                add(byDay, data, pickup.date(), type, label, putOut, filter, locale);
            }
        }
        for (ManualEntry entry : data.manual()) {
            if (entry.date().isBefore(from) || entry.date().isAfter(to)) {
                continue;
            }
            // a manual entry is what the owner entered for this date: put out if its type is a kerbside type
            String label = entry.type() == WasteType.OTHER ? entry.note() : null;
            add(byDay, data, entry.date(), entry.type(), label, true, filter, locale);
        }
        List<Day> days = new ArrayList<>();
        byDay.forEach((date, items) -> {
            List<Item> sorted = new ArrayList<>();
            items.forEach((key, putOut) -> sorted.add(new Item(key.type(), key.label(), putOut,
                    shortLabel(data, key, locale))));
            sorted.sort(ORDER);
            days.add(new Day(date, sorted));
        });
        return days;
    }

    /** The built-in short name when the item shows the built-in name of its type, else none. */
    private static String shortLabel(WasteData data, Key key, Locale locale) {
        TypeSetting setting = data.types().get(key.type());
        boolean builtIn = (setting.label() == null || setting.label().isBlank())
                && key.label().equals(key.type().label(locale));
        return builtIn ? key.type().shortLabel(locale) : null;
    }

    private static void add(Map<LocalDate, Map<Key, Boolean>> byDay, WasteData data, LocalDate date, WasteType type,
            String ownLabel, boolean putOut, Set<WasteType> filter, Locale locale) {
        TypeSetting setting = data.types().get(type);
        if (setting.hidden() || (!filter.isEmpty() && !filter.contains(type))) {
            return;
        }
        String label = ownLabel != null && !ownLabel.isBlank() ? ownLabel : setting.label(locale);
        byDay.computeIfAbsent(date, d -> new LinkedHashMap<>()).merge(new Key(type, label), putOut, Boolean::logicalOr);
    }
}
