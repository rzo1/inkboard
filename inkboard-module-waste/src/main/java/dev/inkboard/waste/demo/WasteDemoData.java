package dev.inkboard.waste.demo;

import dev.inkboard.waste.config.ManualEntry;
import dev.inkboard.waste.config.TypeSetting;
import dev.inkboard.waste.store.FetchState;
import dev.inkboard.waste.store.StoredPickup;
import dev.inkboard.waste.store.SubscriptionView;
import dev.inkboard.waste.type.WasteRule;
import dev.inkboard.waste.type.WasteType;
import dev.inkboard.waste.widget.WasteData;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A fixed, made-up waste calendar for the gallery and render tests (no real address or municipality): residual and
 * organic waste every two weeks on Tuesday (alternating), paper every four weeks on Thursday, the yellow bag every
 * two weeks on Friday, glass monthly, plus a manual bulky waste pickup and a "Christbaumabholung" in January.
 * Pickup days are relative to the given date, so every clock shows a plausible next fortnight.
 */
public final class WasteDemoData {

    /** The demo subscription's name. */
    public static final String NAME = "Abfuhrkalender (Demo)";

    private WasteDemoData() {
    }

    /**
     * @param today    the day the gallery renders
     * @param fetched  when the demo source was last fetched successfully
     */
    public static WasteData data(LocalDate today, Instant fetched) {
        return data(today, fetched, false);
    }

    /** @param failing the last fetch failed (data stays, warning line under the list) */
    public static WasteData data(LocalDate today, Instant fetched, boolean failing) {
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        List<StoredPickup> pickups = new ArrayList<>();
        for (int week = -1; week < 60; week++) {
            LocalDate start = monday.plusWeeks(week);
            LocalDate tuesday = start.plusDays(1);
            pickups.add(new StoredPickup(1, tuesday, Math.floorMod(week, 2) == 0 ? "Restmüll" : "Biotonne"));
            if (Math.floorMod(week, 2) == 0) {
                pickups.add(new StoredPickup(1, start.plusDays(4), "Gelber Sack"));
            }
            if (Math.floorMod(week, 4) == 1) {
                pickups.add(new StoredPickup(1, start.plusDays(3), "Altpapier (Blaue Tonne)"));
            }
            if (Math.floorMod(week, 4) == 3) {
                pickups.add(new StoredPickup(1, start.plusDays(3), "Glascontainer-Leerung"));
            }
        }
        // the yellow bag on the day after today's date: the evening banner shows in the afternoon
        pickups.add(new StoredPickup(1, today.plusDays(1), "Gelber Sack"));
        pickups.add(new StoredPickup(1, today.plusDays(9), "Schadstoffmobil"));
        pickups.add(new StoredPickup(1, today.plusDays(12), "Wertstoffhof Sonderöffnung"));
        pickups.sort((a, b) -> a.date().compareTo(b.date()));
        List<ManualEntry> manual = List.of(new ManualEntry(1, today.plusDays(6), WasteType.BULKY, "Sperrmüll angemeldet"),
                new ManualEntry(2, today.plusDays(16), WasteType.GREEN, null));
        FetchState state = new FetchState("\"demo\"", null, fetched, fetched, failing ? fetched.plusSeconds(3600) : null,
                failing ? "Timeout" : null, failing ? "TIMEOUT" : null, failing ? 1 : 0, fetched,
                today.minusDays(7), today.plusDays(400), "Europe/Berlin", 60, pickups.size(), 0, List.of());
        SubscriptionView subscription = new SubscriptionView(1, NAME, true, 24, 0, state);
        return new WasteData(List.of(subscription), pickups, manual, true, WasteRule.DEFAULTS, Map.of());
    }

    /** No pickups at all in the window (empty state). */
    public static WasteData empty(Instant fetched) {
        FetchState state = new FetchState(null, null, fetched, fetched, null, null, null, 0, fetched, null, null,
                "Europe/Berlin", 0, 0, 0, List.of());
        return new WasteData(List.of(new SubscriptionView(1, NAME, true, 24, 0, state)), List.of(), List.of(), false,
                WasteRule.DEFAULTS, Map.of());
    }

    /** A source that never answered (error box). */
    public static WasteData unreachable(Instant attempted) {
        FetchState state = new FetchState(null, null, attempted, null, attempted, "Connection refused", "NETWORK", 3,
                null, null, null, null, 0, 0, 0, List.of());
        return new WasteData(List.of(new SubscriptionView(1, NAME, true, 24, 0, state)), List.of(), List.of(), false,
                WasteRule.DEFAULTS, Map.of());
    }

    /** Type settings hiding one type and renaming another (web UI behaviour in render tests). */
    public static Map<WasteType, TypeSetting> customTypes() {
        return Map.of(WasteType.GLASS, new TypeSetting(WasteType.GLASS, true, null),
                WasteType.PACKAGING, new TypeSetting(WasteType.PACKAGING, false, "Gelbe Tonne"));
    }
}
