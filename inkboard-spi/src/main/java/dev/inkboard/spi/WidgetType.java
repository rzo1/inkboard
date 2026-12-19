package dev.inkboard.spi;

import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import jakarta.json.JsonObject;
import java.awt.Graphics2D;
import java.awt.Rectangle;

/**
 * A kind of widget that can be placed on a page. Instances are stateless and thread-safe;
 * rendering must be deterministic for a given clock ({@link RenderContext#clock()}) and data.
 */
public interface WidgetType {

    /** Unique id, {@code "<module id>.<name>"}, for example {@code "calendar.agenda"}. */
    String id();

    /** Name shown in the widget palette of the editor. */
    LocalizedText name();

    /**
     * Describes the configuration of a widget instance; drives the generic config form of the
     * editor and the validation of saved configurations. May be computed per call (for example
     * options that come from the database).
     */
    ConfigSchema configSchema();

    /** Smallest useful size in grid cells. */
    GridSize minSize();

    /** Size of a newly added widget in grid cells. */
    GridSize defaultSize();

    /**
     * Draws the widget.
     *
     * @param g      clipped to {@code bounds}, rendering hints already set; the implementation may
     *               change its state freely (the core hands out a fresh graphics object per widget)
     * @param bounds the widget's area on the page canvas in pixels
     * @param config the instance configuration, already completed with the defaults of
     *               {@link #configSchema()}: every field of the schema is present with a valid type
     * @param ctx    target, clock, battery level, fonts and gray palette
     * @throws RuntimeException the core then draws an error box in place of the widget; the rest
     *                          of the page is not affected
     */
    void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx);
}
