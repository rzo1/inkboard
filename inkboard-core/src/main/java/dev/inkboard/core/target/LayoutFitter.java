package dev.inkboard.core.target;

import dev.inkboard.spi.GridSize;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Fits the widgets of a page into a changed grid (a target's rotation, size or footer changed, so
 * the number of rows changed). Pure logic.
 *
 * <p>If all widgets are inside the grid and none overlaps another, nothing changes. Otherwise widgets
 * that are inside the grid keep their place where possible. Every other widget is shrunk to the grid
 * (never below its type's minimum size) and moved up/left into it; overlaps are then resolved by
 * pushing a widget down (or, if there is no room below, up) to the nearest free place, shrinking its
 * height step by step (not below the minimum) if it fits nowhere at its height. If a widget
 * cannot be placed, the page cannot be fitted ({@link Optional#empty()}) and the caller refuses
 * the change. The order of the list is kept. Overlaps are resolved in reading order, with
 * "pinned" widgets (e.g. restored from {@link LayoutMemory}) placed before all others.
 */
public final class LayoutFitter {

    private LayoutFitter() {
    }

    /**
     * @param minSize minimum size of a widget type (unknown types: 1x1)
     * @return the widgets inside {@code columns x rows} without overlaps, or empty if impossible
     */
    public static Optional<List<WidgetData>> fit(List<WidgetData> widgets, int columns, int rows,
            Function<String, GridSize> minSize) {
        return fit(widgets, columns, rows, minSize, Set.of());
    }

    /**
     * @param pinned ids of widgets that are placed first when overlaps are resolved
     */
    public static Optional<List<WidgetData>> fit(List<WidgetData> widgets, int columns, int rows,
            Function<String, GridSize> minSize, Set<String> pinned) {
        if (widgets.stream().allMatch(widget -> inside(widget, columns, rows)) && !overlapping(widgets)) {
            return Optional.of(widgets);
        }
        List<WidgetData> clamped = new ArrayList<>();
        for (WidgetData widget : widgets) {
            GridSize min = minSize.apply(widget.type());
            int w = Math.min(widget.w(), columns);
            int h = Math.min(widget.h(), rows);
            if (w < Math.max(1, min.w()) || h < Math.max(1, min.h())) {
                return Optional.empty();
            }
            int x = Math.max(0, Math.min(widget.x(), columns - w));
            int y = Math.max(0, Math.min(widget.y(), rows - h));
            clamped.add(new WidgetData(widget.id(), widget.type(), x, y, w, h, widget.config()));
        }
        // place top to bottom: earlier rows keep their place, later ones move
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < clamped.size(); i++) {
            order.add(i);
        }
        // in the original reading order, so a widget that was higher keeps priority over one below it
        order.sort(Comparator.comparingInt((Integer i) -> pinned.contains(widgets.get(i).id()) ? 0 : 1)
                .thenComparingInt(i -> widgets.get(i).y()).thenComparingInt(i -> widgets.get(i).x())
                .thenComparingInt(i -> i));
        WidgetData[] placed = new WidgetData[clamped.size()];
        List<WidgetData> done = new ArrayList<>();
        for (int index : order) {
            WidgetData full = clamped.get(index);
            int minHeight = Math.max(1, minSize.apply(full.type()).h());
            WidgetData result = null;
            // the full height first, then shrunk row by row down to the type's minimum
            for (int h = full.h(); h >= minHeight && result == null; h--) {
                int start = Math.max(0, Math.min(widgets.get(index).y(), rows - h));
                WidgetData widget = new WidgetData(full.id(), full.type(), full.x(), start, full.w(), h,
                        full.config());
                for (int y = widget.y(); y + h <= rows && result == null; y++) {
                    result = freeAt(widget, y, done);
                }
                for (int y = widget.y() - 1; y >= 0 && result == null; y--) {
                    result = freeAt(widget, y, done);
                }
            }
            if (result == null) {
                return Optional.empty();
            }
            placed[index] = result;
            done.add(result);
        }
        return Optional.of(List.of(placed));
    }

    private static boolean overlapping(List<WidgetData> widgets) {
        for (int i = 0; i < widgets.size(); i++) {
            for (int j = i + 1; j < widgets.size(); j++) {
                if (WidgetValidator.overlap(widgets.get(i), widgets.get(j))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static WidgetData freeAt(WidgetData widget, int y, List<WidgetData> placed) {
        WidgetData candidate = new WidgetData(widget.id(), widget.type(), widget.x(), y, widget.w(), widget.h(),
                widget.config());
        return placed.stream().anyMatch(other -> WidgetValidator.overlap(candidate, other)) ? null : candidate;
    }

    static boolean inside(WidgetData widget, int columns, int rows) {
        return widget.x() >= 0 && widget.y() >= 0 && widget.x() + widget.w() <= columns
                && widget.y() + widget.h() <= rows;
    }
}
