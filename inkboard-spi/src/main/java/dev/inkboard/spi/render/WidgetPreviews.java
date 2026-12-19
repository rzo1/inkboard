package dev.inkboard.spi.render;

import dev.inkboard.spi.WidgetType;
import jakarta.json.JsonObject;
import java.time.Instant;
import java.util.Locale;

/**
 * Renders one widget alone through the core's render pipeline (the same one as the Kindle endpoint
 * and the editor's widget previews: grid cell size, inner gap, rendering hints, error box,
 * quantization to the target's gray levels, PNG encoding). Provided by the core as a CDI bean.
 *
 * <p>Meant for module previews of unsaved data, for example a message that is still being edited:
 * the module passes a {@link WidgetType} that draws the draft with the module's real widget code.
 * The type does not need to be registered.
 */
public interface WidgetPreviews {

    /**
     * @param type     the widget type that draws (its {@link WidgetType#configSchema()} completes {@code config})
     * @param config   widget configuration, may be {@code null} (defaults)
     * @param w        width in grid cells, clamped to 1..12
     * @param h        height in grid cells, clamped to at least 1
     * @param targetId target whose canvas size, footer band, locale, time zone and gray levels are used;
     *                 {@code null}: the default settings of a new target (Kindle Paperwhite 3, de-DE, Europe/Berlin)
     * @param locale   overrides the language of the target, or {@code null}
     * @param at       render instant, or {@code null} for now
     * @return 8-bit grayscale PNG of the widget's pixel size on that target's grid
     * @throws java.util.NoSuchElementException if {@code targetId} names no target
     */
    byte[] widgetPng(WidgetType type, JsonObject config, int w, int h, String targetId, Locale locale, Instant at);
}
