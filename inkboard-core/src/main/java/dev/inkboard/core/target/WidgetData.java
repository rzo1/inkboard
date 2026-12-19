package dev.inkboard.core.target;

/**
 * A widget instance as the editor sends it and the renderer needs it.
 *
 * @param id     id of an existing widget of the page, or {@code null} for a new one
 * @param type   widget type id, for example {@code core.clock}
 * @param x      left column, 0-based
 * @param y      top row, 0-based
 * @param w      width in columns
 * @param h      height in rows
 * @param config configuration as JSON object text
 */
public record WidgetData(String id, String type, int x, int y, int w, int h, String config) {

    public static WidgetData of(WidgetEntity entity) {
        return new WidgetData(entity.getId(), entity.getType(), entity.getX(), entity.getY(), entity.getW(),
                entity.getH(), entity.getConfig());
    }
}
