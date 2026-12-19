package dev.inkboard.mealplan.widget;

import dev.inkboard.mealplan.domain.DateRange;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

/**
 * What the meal plan widget draws: one column per shown slot and one row per shown day. Pure data;
 * the Java2D renderer only lays it out.
 *
 * @param range   the days considered (before hiding empty days)
 * @param columns shown slots in slot order
 * @param rows    shown days in date order
 */
public record MealWidgetView(DateRange range, List<Column> columns, List<Row> rows) {

    public MealWidgetView {
        columns = List.copyOf(columns);
        rows = List.copyOf(rows);
    }

    /** True if no cell has a meal (the renderer shows an "empty" hint instead of a grid). */
    public boolean isEmpty() {
        return rows.stream().noneMatch(Row::hasMeals);
    }

    /** @param label slot name in the target's locale */
    public record Column(String slotId, String label) {
    }

    /**
     * @param today       the row is today in the target zone
     * @param highlighted today and highlighting is enabled
     * @param past        before today (a renderer may draw it lighter)
     * @param cells       one per column, same order
     */
    public record Row(LocalDate date, DayOfWeek dayOfWeek, boolean today, boolean highlighted, boolean past,
            List<Cell> cells) {

        public Row {
            cells = List.copyOf(cells);
        }

        public boolean hasMeals() {
            return cells.stream().anyMatch(Cell::hasMeal);
        }
    }

    /**
     * @param text      display text, shortened with "…" if needed; {@code null} for no meal
     * @param truncated whether the text was shortened
     * @param hasNotes  the entry has notes (the widget does not show them; a renderer may add a mark)
     */
    public record Cell(String slotId, String text, boolean truncated, boolean hasNotes) {

        public boolean hasMeal() {
            return text != null;
        }
    }
}
