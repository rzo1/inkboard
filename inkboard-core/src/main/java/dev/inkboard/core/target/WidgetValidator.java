package dev.inkboard.core.target;

import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.render.GridGeometry;
import dev.inkboard.core.web.ApiException;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.web.JsonRequests;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Checks the widgets the editor wants to save against the widget types and the grid of the target. */
@ApplicationScoped
public class WidgetValidator {

    @Inject
    private ModuleRegistry registry;

    /**
     * @param widgets JSON array of {@code {id?, type, x, y, w, h, config?}}
     * @return the widgets with their configuration completed with the defaults of the type
     * @throws ApiException 400 {@code validation_failed} with one detail per problem
     */
    public List<WidgetData> validate(JsonValue widgets, GridGeometry grid) {
        if (!(widgets instanceof JsonArray array)) {
            throw ApiException.invalid("widgets: must be an array");
        }
        if (array.size() > TargetService.MAX_WIDGETS_PER_PAGE) {
            throw ApiException.badRequest("validation_failed",
                    "At most " + TargetService.MAX_WIDGETS_PER_PAGE + " widgets per page");
        }
        List<String> problems = new ArrayList<>();
        List<WidgetData> result = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            String where = "widgets[" + i + "]";
            if (!(array.get(i) instanceof JsonObject json)) {
                problems.add(where + ": must be an object");
                continue;
            }
            result.add(validate(json, grid, where, problems));
        }
        // widgets of a page must not overlap (the editor prevents it; the API enforces it); only
        // checked when every widget is valid on its own, positions of invalid ones are meaningless
        boolean eachValid = problems.isEmpty();
        for (int i = 0; eachValid && i < result.size(); i++) {
            for (int j = 0; j < i; j++) {
                if (overlap(result.get(i), result.get(j))) {
                    problems.add("widgets[" + i + "]: overlaps widgets[" + j + "]");
                }
            }
        }
        if (!problems.isEmpty()) {
            throw new ApiException(400, "validation_failed", "The widgets are not valid", problems);
        }
        return result;
    }

    /** One widget; {@code grid == null} skips the position check (widget preview). */
    public WidgetData validate(JsonObject json, GridGeometry grid, String where, List<String> problems) {
        String id = JsonRequests.string(json, "id");
        String typeId = JsonRequests.string(json, "type");
        Integer x = JsonRequests.integer(json, "x");
        Integer y = JsonRequests.integer(json, "y");
        Integer w = JsonRequests.integer(json, "w");
        Integer h = JsonRequests.integer(json, "h");
        JsonValue configValue = json.get("config");
        JsonObject config = null;
        if (configValue instanceof JsonObject object) {
            config = object;
        } else if (configValue != null && configValue != JsonValue.NULL) {
            problems.add(where + ".config: must be an object");
        }
        Optional<WidgetType> type = typeId == null ? Optional.empty() : registry.widgetType(typeId);
        if (type.isEmpty()) {
            problems.add(where + ".type: unknown widget type" + (typeId == null ? "" : " '" + typeId + "'"));
            return new WidgetData(id, typeId, 0, 0, 1, 1, "{}");
        }
        GridSize defaults = type.get().defaultSize();
        int width = w == null ? defaults.w() : w;
        int height = h == null ? defaults.h() : h;
        int left = x == null ? 0 : x;
        int top = y == null ? 0 : y;
        GridSize min = type.get().minSize();
        if (width < min.w() || height < min.h()) {
            problems.add(where + ": smaller than the minimum size " + min.w() + "x" + min.h() + " of " + typeId);
        }
        if (grid != null && !grid.contains(left, top, width, height)) {
            problems.add(where + ": outside of the grid (" + grid.columns() + " columns, " + grid.rows() + " rows)");
        }
        if (grid == null && (width < 1 || width > GridSize.COLUMNS || height < 1 || height > 200)) {
            problems.add(where + ": invalid size");
        }
        ConfigSchema schema = type.get().configSchema();
        for (String problem : schema.validate(config)) {
            problems.add(where + ".config." + problem);
        }
        return new WidgetData(id, typeId, left, top, width, height, schema.resolve(config).toString());
    }

    static boolean overlap(WidgetData a, WidgetData b) {
        return a.x() < b.x() + b.w() && b.x() < a.x() + a.w() && a.y() < b.y() + b.h() && b.y() < a.y() + a.h();
    }
}
