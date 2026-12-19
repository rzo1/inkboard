package dev.inkboard.mealplan.demo;

import dev.inkboard.mealplan.domain.IsoWeek;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealSlot;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Fixed, realistic demo data for the screenshot gallery and for tests. Deterministic: no randomness,
 * no system clock.
 *
 * <p>Clock: Wednesday 2026-12-09 17:30 Europe/Berlin (ISO week 2026-W50, Mon 07.12. – Sun 13.12.).
 * The previous week (2026-W49) is fully planned, so "copy last week" has something to copy. The
 * current week has gaps on purpose: Saturday is completely empty (shows "hide empty days"), Thursday
 * has no breakfast, and Friday's lunch is a very long text (shows the ellipsis). Next week (2026-W51)
 * has three entries, so the "next 7 days" range differs visibly from "current week".
 */
public final class MealPlanDemoData {

    public static final ZoneId ZONE = ZoneId.of("Europe/Berlin");
    public static final Instant NOW = ZonedDateTime.of(2026, 12, 9, 17, 30, 0, 0, ZONE).toInstant();
    public static final Clock CLOCK = Clock.fixed(NOW, ZONE);

    public static final IsoWeek PREVIOUS_WEEK = IsoWeek.parse("2026-W49");
    public static final IsoWeek CURRENT_WEEK = IsoWeek.parse("2026-W50");
    public static final IsoWeek NEXT_WEEK = IsoWeek.parse("2026-W51");

    public static final String LONG_TEXT =
            "Selbstgemachte Käsespätzle mit Röstzwiebeln, grünem Salat und Gurken-Dill-Joghurt für alle";

    private static final String B = MealSlot.BREAKFAST;
    private static final String L = MealSlot.LUNCH;
    private static final String D = MealSlot.DINNER;

    private MealPlanDemoData() {
    }

    public static List<MealSlot> slots() {
        return MealSlot.defaults();
    }

    /** All demo entries (previous, current and next week). */
    public static List<MealEntry> entries() {
        List<MealEntry> all = new ArrayList<>();
        all.addAll(previousWeek());
        all.addAll(currentWeek());
        all.addAll(nextWeek());
        return List.copyOf(all);
    }

    /** 2026-W49, every day and slot planned. */
    public static List<MealEntry> previousWeek() {
        LocalDate mon = PREVIOUS_WEEK.monday();
        List<MealEntry> e = new ArrayList<>();
        String[][] week = {
                {"Müsli mit Äpfeln", "Linsensuppe mit Spätzle", "Brotzeit mit Käse"},
                {"Rührei auf Vollkornbrot", "Maultaschen in Brühe", "Gemüsesuppe"},
                {"Müsli mit Äpfeln", "Spaghetti Bolognese", "Flammkuchen"},
                {"Joghurt mit Beeren", "Käsespätzle mit Röstzwiebeln", "Tomatenbrot"},
                {"Müsli mit Äpfeln", "Fischstäbchen mit Kartoffelpüree", "Pizza"},
                {"Brötchen mit Frischkäse", "Grünkohl mit Kartoffeln", "Raclette"},
                {"Pfannkuchen", "Sauerbraten mit Rotkohl und Klößen", "Brotzeit"},
        };
        for (int d = 0; d < week.length; d++) {
            LocalDate date = mon.plusDays(d);
            e.add(MealEntry.of(date, B, week[d][0]));
            e.add(MealEntry.of(date, L, week[d][1]));
            e.add(MealEntry.of(date, D, week[d][2]));
        }
        return e;
    }

    /** 2026-W50 with gaps: Thursday no breakfast, Saturday empty, Friday lunch very long. */
    public static List<MealEntry> currentWeek() {
        LocalDate mon = CURRENT_WEEK.monday();
        return List.of(
                MealEntry.of(mon, B, "Müsli mit Äpfeln"),
                MealEntry.of(mon, L, "Schupfnudeln mit Sauerkraut"),
                MealEntry.of(mon, D, "Brotzeit mit Käse"),
                MealEntry.of(mon.plusDays(1), B, "Rührei auf Vollkornbrot"),
                MealEntry.of(mon.plusDays(1), L, "Gemüselasagne"),
                new MealEntry(mon.plusDays(1), D, "Kürbissuppe", "Rest vom Mittag aufwärmen"),
                MealEntry.of(mon.plusDays(2), B, "Müsli mit Äpfeln"),
                MealEntry.of(mon.plusDays(2), L, "Maultaschen in Brühe"),
                MealEntry.of(mon.plusDays(2), D, "Flammkuchen mit Lauch"),
                MealEntry.of(mon.plusDays(3), L, "Kartoffelsuppe mit Würstchen"),
                MealEntry.of(mon.plusDays(3), D, "Ofengemüse mit Feta"),
                MealEntry.of(mon.plusDays(4), B, "Joghurt mit Beeren"),
                MealEntry.of(mon.plusDays(4), L, LONG_TEXT),
                MealEntry.of(mon.plusDays(4), D, "Pizza"),
                // Saturday (mon + 5) intentionally empty
                MealEntry.of(mon.plusDays(6), B, "Pfannkuchen"),
                MealEntry.of(mon.plusDays(6), L, "Rinderrouladen mit Spätzle und Rotkohl"),
                MealEntry.of(mon.plusDays(6), D, "Brotzeit"));
    }

    /** 2026-W51, partially planned. */
    public static List<MealEntry> nextWeek() {
        LocalDate mon = NEXT_WEEK.monday();
        return List.of(
                MealEntry.of(mon, L, "Linsensuppe mit Spätzle"),
                MealEntry.of(mon.plusDays(1), D, "Käsespätzle mit Röstzwiebeln"),
                MealEntry.of(mon.plusDays(2), L, "Grünkohl mit Kartoffeln"));
    }
}
