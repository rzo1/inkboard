package dev.inkboard.mealplan.widget;

import dev.inkboard.mealplan.domain.DateRange;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealKey;
import dev.inkboard.mealplan.domain.MealSlot;
import dev.inkboard.mealplan.domain.MealWeeks;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Pure function from entries, slots and widget config to the widget's rows. */
public final class MealWidgetModel {

    private MealWidgetModel() {
    }

    /**
     * @param entries entries of (at least) the shown range; others are ignored
     * @param slots   all slots (active and inactive)
     * @param now     render time (the target's clock)
     * @param zone    target time zone; {@code null} = Europe/Berlin
     * @param locale  for the column labels
     */
    public static MealWidgetView build(Collection<MealEntry> entries, Collection<MealSlot> slots,
            MealWidgetConfig config, Instant now, ZoneId zone, Locale locale) {
        ZoneId z = MealWeeks.zoneOrDefault(zone);
        DateRange range = config.range().resolve(now, z);
        LocalDate today = MealWeeks.today(now, z);

        List<MealSlot> shown = shownSlots(slots, config.slotIds());
        List<MealWidgetView.Column> columns = shown.stream()
                .map(s -> new MealWidgetView.Column(s.id(), s.name().in(locale)))
                .toList();

        Map<MealKey, MealEntry> byKey = new HashMap<>();
        for (MealEntry e : entries) {
            if (range.contains(e.date())) {
                byKey.put(e.key(), e);
            }
        }

        List<MealWidgetView.Row> rows = new ArrayList<>(7);
        for (LocalDate date : range.days()) {
            List<MealWidgetView.Cell> cells = new ArrayList<>(shown.size());
            for (MealSlot slot : shown) {
                MealEntry e = byKey.get(new MealKey(date, slot.id()));
                if (e == null) {
                    cells.add(new MealWidgetView.Cell(slot.id(), null, false, false));
                } else {
                    String text = TextEllipsis.truncate(e.text(), config.maxTextLength());
                    cells.add(new MealWidgetView.Cell(slot.id(), text, !text.equals(e.text()), e.notes() != null));
                }
            }
            boolean isToday = date.equals(today);
            MealWidgetView.Row row = new MealWidgetView.Row(date, date.getDayOfWeek(), isToday,
                    isToday && config.highlightToday(), date.isBefore(today), cells);
            if (!config.hideEmptyDays() || row.hasMeals()) {
                rows.add(row);
            }
        }
        return new MealWidgetView(range, columns, rows);
    }

    private static List<MealSlot> shownSlots(Collection<MealSlot> slots, List<String> selected) {
        Set<String> wanted = new HashSet<>(selected);
        return slots.stream()
                .filter(MealSlot::active)
                .filter(s -> wanted.isEmpty() || wanted.contains(s.id()))
                .sorted(MealSlot.ORDER)
                .toList();
    }
}
