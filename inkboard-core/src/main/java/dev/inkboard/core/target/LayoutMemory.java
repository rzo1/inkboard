package dev.inkboard.core.target;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The widget geometry of a page per grid ({@code "12x16"}), kept in {@code core_page.layout_memory},
 * so that a grid change (rotation, size, footer) is reversible: the layout of the grid that is left
 * is remembered, and the geometry remembered for the new grid is restored for every widget that
 * still exists; widgets added since keep their current geometry, and {@link LayoutFitter} resolves
 * what then overlaps or does not fit (remembered widgets first). At most
 * {@link #MAX_GRIDS} grids are kept (the most recently left ones). Pure logic.
 */
public final class LayoutMemory {

    public static final int MAX_GRIDS = 4;

    private record Box(int x, int y, int w, int h) {
    }

    /** Insertion order = age; the last entry was remembered last. */
    private final LinkedHashMap<String, Map<String, Box>> grids;

    private LayoutMemory(LinkedHashMap<String, Map<String, Box>> grids) {
        this.grids = grids;
    }

    public static String key(int columns, int rows) {
        return columns + "x" + rows;
    }

    /** Reads the stored JSON; anything unreadable counts as empty. */
    public static LayoutMemory parse(String json) {
        LinkedHashMap<String, Map<String, Box>> grids = new LinkedHashMap<>();
        if (json == null || json.isBlank()) {
            return new LayoutMemory(grids);
        }
        try {
            JsonObject object = Json.createReader(new StringReader(json)).readObject();
            for (Map.Entry<String, JsonValue> grid : object.entrySet()) {
                Map<String, Box> boxes = new HashMap<>();
                for (JsonValue value : grid.getValue().asJsonArray()) {
                    JsonObject box = value.asJsonObject();
                    boxes.put(box.getString("id"),
                            new Box(box.getInt("x"), box.getInt("y"), box.getInt("w"), box.getInt("h")));
                }
                grids.put(grid.getKey(), boxes);
            }
        } catch (JsonException | ClassCastException | NullPointerException e) {
            grids.clear();
        }
        return new LayoutMemory(grids);
    }

    /** Remembers the geometry of {@code widgets} for the grid {@code key}. */
    public void remember(String key, List<WidgetData> widgets) {
        Map<String, Box> boxes = new HashMap<>();
        for (WidgetData widget : widgets) {
            boxes.put(widget.id(), new Box(widget.x(), widget.y(), widget.w(), widget.h()));
        }
        grids.remove(key);
        grids.put(key, boxes);
        while (grids.size() > MAX_GRIDS) {
            grids.remove(grids.keySet().iterator().next());
        }
    }

    /**
     * The widgets with the geometry remembered for grid {@code key} where there is one (widgets
     * deleted since are ignored; widgets added since keep their current geometry); order, types and
     * configuration are those of {@code widgets}. Empty if nothing is remembered for any of them. The
     * result may overlap or leave the grid: the caller fits it ({@link LayoutFitter}, with the
     * {@link #remembered remembered} widgets pinned).
     */
    public Optional<List<WidgetData>> restore(String key, List<WidgetData> widgets) {
        Set<String> ids = remembered(key, widgets);
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Box> boxes = grids.get(key);
        List<WidgetData> restored = new ArrayList<>();
        for (WidgetData widget : widgets) {
            Box box = ids.contains(widget.id()) ? boxes.get(widget.id()) : null;
            restored.add(box == null ? widget
                    : new WidgetData(widget.id(), widget.type(), box.x(), box.y(), box.w(), box.h(), widget.config()));
        }
        return Optional.of(restored);
    }

    /** Ids of {@code widgets} with a remembered geometry for grid {@code key}. */
    public Set<String> remembered(String key, List<WidgetData> widgets) {
        Map<String, Box> boxes = grids.get(key);
        Set<String> ids = new HashSet<>();
        if (boxes != null) {
            for (WidgetData widget : widgets) {
                Box box = widget.id() == null ? null : boxes.get(widget.id());
                if (box != null && box.w() > 0 && box.h() > 0) {
                    ids.add(widget.id());
                }
            }
        }
        return ids;
    }

    public String toJson() {
        JsonObjectBuilder object = Json.createObjectBuilder();
        grids.forEach((key, boxes) -> {
            JsonArrayBuilder array = Json.createArrayBuilder();
            boxes.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> array.add(Json
                    .createObjectBuilder().add("id", entry.getKey()).add("x", entry.getValue().x())
                    .add("y", entry.getValue().y()).add("w", entry.getValue().w()).add("h", entry.getValue().h())));
            object.add(key, array);
        });
        return object.build().toString();
    }
}
