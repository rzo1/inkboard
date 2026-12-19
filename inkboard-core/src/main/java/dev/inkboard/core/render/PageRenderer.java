package dev.inkboard.core.render;

import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.render.NoticeBox;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.spi.render.TextPainter.Align;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The render pipeline: page -> grid -> widgets -> quantization to the target's gray levels ->
 * rotation. The Kindle endpoint and the previews of the admin API use this one class.
 *
 * <p>A widget that fails (exception, unknown type, broken configuration) is replaced by an error
 * box in its area; the page is always produced. Deterministic for a given context and data.
 */
public final class PageRenderer {

    private static final Logger LOG = LogManager.getLogger(PageRenderer.class);

    private final ModuleRegistry registry;

    public PageRenderer(ModuleRegistry registry) {
        this.registry = registry;
    }

    /**
     * Renders a page as the device shows it.
     *
     * @param ctx    its target describes the page canvas (already turned for 90/270 degrees)
     * @param footer the "last updated" footer; its band is reserved, widgets never overlap it
     * @return quantized image in device orientation: for rotation 90 and 270 its width and height
     *         are those of the canvas swapped
     */
    public BufferedImage renderPage(List<WidgetData> widgets, RenderContext ctx, FooterSettings footer) {
        return renderPage(widgets, ctx, footer, true);
    }

    /** @param rotate {@code false} skips only the final rotation (logical view of the layout editor) */
    public BufferedImage renderPage(List<WidgetData> widgets, RenderContext ctx, FooterSettings footer,
            boolean rotate) {
        BufferedImage canvas = canvas(ctx.target().width(), ctx.target().height(), ctx);
        PageLayout layout = PageLayout.of(canvas.getWidth(), canvas.getHeight(), footer);
        List<WidgetData> ordered = new ArrayList<>(widgets);
        // top to bottom, left to right; the sort is stable, so equal positions keep their stored order
        ordered.sort(Comparator.comparingInt(WidgetData::y).thenComparingInt(WidgetData::x));
        int gap = ctx.px(8);
        for (WidgetData widget : ordered) {
            Rectangle cell = saneBounds(layout, widget).intersection(layout.gridArea());
            Rectangle inner = new Rectangle(cell.x + gap, cell.y + gap, cell.width - 2 * gap, cell.height - 2 * gap);
            if (inner.width < 4 || inner.height < 4) {
                continue;
            }
            renderWidget(canvas, inner, widget, ctx);
        }
        // after the widgets: their data reports feed the stale marker
        paintFooter(canvas, layout, ctx, footer);
        return finish(canvas, ctx, rotate);
    }

    /**
     * Renders one widget alone, in the pixel size it has on the target's grid, not rotated and
     * without footer (preview in the editor).
     */
    public BufferedImage renderWidget(WidgetData widget, RenderContext ctx, FooterSettings footer) {
        return renderWidget(widget, null, ctx, footer);
    }

    /**
     * Like {@link #renderWidget(WidgetData, RenderContext, FooterSettings)}, but drawn by the given
     * type instead of the registered one of {@code widget.type()} (module previews of unsaved data,
     * see {@link dev.inkboard.spi.render.WidgetPreviews}).
     *
     * @param type {@code null}: the registered type
     */
    public BufferedImage renderWidget(WidgetData widget, WidgetType type, RenderContext ctx, FooterSettings footer) {
        PageLayout layout = PageLayout.of(ctx.target().width(), ctx.target().height(), footer);
        Rectangle cell = saneBounds(layout, new WidgetData(widget.id(), widget.type(), 0, 0, widget.w(), widget.h(),
                widget.config()));
        int gap = ctx.px(8);
        BufferedImage canvas = canvas(Math.max(cell.width, 2 * gap + 4), Math.max(cell.height, 2 * gap + 4), ctx);
        Rectangle inner = new Rectangle(gap, gap, canvas.getWidth() - 2 * gap, canvas.getHeight() - 2 * gap);
        renderWidget(canvas, inner, widget, type, ctx);
        return finish(canvas, ctx, false);
    }

    /** A page that only shows a message (for example "no page configured"), with the footer. */
    public BufferedImage renderMessage(String title, String text, RenderContext ctx, FooterSettings footer) {
        BufferedImage canvas = canvas(ctx.target().width(), ctx.target().height(), ctx);
        PageLayout layout = PageLayout.of(canvas.getWidth(), canvas.getHeight(), footer);
        Rectangle grid = layout.gridArea();
        Graphics2D g = graphics(canvas, ctx);
        try {
            int margin = ctx.px(80);
            Rectangle area = new Rectangle(grid.x + margin, grid.y + grid.height / 4, grid.width - 2 * margin,
                    grid.height / 2);
            g.setFont(ctx.fonts().bold(ctx.px(56)));
            List<String> titleLines = TextPainter.wrap(title, g.getFontMetrics(), area.width);
            int y = TextPainter.drawLines(g, titleLines, area, Align.CENTER);
            g.setFont(ctx.fonts().regular(ctx.px(36)));
            g.setColor(ctx.palette().dark());
            Rectangle rest = new Rectangle(area.x, y + ctx.px(30), area.width, area.y + area.height - y - ctx.px(30));
            TextPainter.drawLines(g, TextPainter.wrap(text, g.getFontMetrics(), rest.width), rest, Align.CENTER);
        } finally {
            g.dispose();
        }
        paintFooter(canvas, layout, ctx, footer);
        return finish(canvas, ctx, true);
    }

    private static void paintFooter(BufferedImage canvas, PageLayout layout, RenderContext ctx, FooterSettings footer) {
        if (layout.footer() == null) {
            return;
        }
        Graphics2D g = graphics(canvas, ctx);
        try {
            FooterPainter.paint(g, layout.footer(), ctx, footer);
        } catch (RuntimeException e) {
            // the footer must never cost the image
            LOG.warn("Footer failed to render: {}", e.toString());
        } finally {
            g.dispose();
        }
    }

    private static BufferedImage canvas(int width, int height, RenderContext ctx) {
        BufferedImage canvas = GrayImages.create(width, height);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setColor(ctx.palette().white());
            g.fillRect(0, 0, width, height);
        } finally {
            g.dispose();
        }
        return canvas;
    }

    private static Graphics2D graphics(BufferedImage canvas, RenderContext ctx) {
        Graphics2D g = canvas.createGraphics();
        TextPainter.applyHints(g);
        g.setColor(ctx.palette().black());
        g.setFont(ctx.fonts().regular(ctx.px(32)));
        return g;
    }

    private static BufferedImage finish(BufferedImage canvas, RenderContext ctx, boolean rotate) {
        GrayImages.quantize(canvas, ctx.palette());
        return rotate ? GrayImages.rotate(canvas, ctx.target().rotation()) : canvas;
    }

    /** Grid bounds that cannot overflow, whatever is stored. */
    private static Rectangle saneBounds(PageLayout layout, WidgetData widget) {
        GridGeometry grid = layout.grid();
        int x = clamp(widget.x(), 0, grid.columns() - 1);
        int y = clamp(widget.y(), 0, 10_000);
        int w = clamp(widget.w(), 1, grid.columns() - x);
        int h = clamp(widget.h(), 1, 10_000);
        return layout.cell(x, y, w, h);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private void renderWidget(BufferedImage canvas, Rectangle bounds, WidgetData widget, RenderContext ctx) {
        renderWidget(canvas, bounds, widget, null, ctx);
    }

    private void renderWidget(BufferedImage canvas, Rectangle bounds, WidgetData widget, WidgetType given,
            RenderContext ctx) {
        Optional<WidgetType> type = given != null ? Optional.of(given)
                : widget.type() == null ? Optional.empty() : registry.widgetType(widget.type());
        if (type.isEmpty()) {
            errorBox(canvas, bounds, ctx,
                    CoreMessages.get(ctx.locale(), "render.widgetError.unknownType", String.valueOf(widget.type())));
            return;
        }
        Graphics2D g = graphics(canvas, ctx);
        try {
            g.setClip(bounds);
            JsonObject config = type.get().configSchema().resolve(parse(widget.config()));
            type.get().render(g, new Rectangle(bounds), config,
                    widget.id() == null ? ctx : ctx.forWidget(widget.id()));
        } catch (Exception | StackOverflowError | LinkageError | AssertionError e) {
            LOG.warn("Widget {} of type {} failed to render: {}", widget.id(), widget.type(), e.toString());
            LOG.debug("Widget render failure", e);
            errorBox(canvas, bounds, ctx, type.get().name().get(ctx.locale()));
        } finally {
            g.dispose();
        }
    }

    private static JsonObject parse(String config) {
        if (config == null || config.isBlank()) {
            return JsonObject.EMPTY_JSON_OBJECT;
        }
        try (JsonReader reader = Json.createReader(new StringReader(config))) {
            return reader.readObject();
        } catch (RuntimeException e) {
            return JsonObject.EMPTY_JSON_OBJECT;
        }
    }

    /** Replaces whatever the widget drew by a framed notice with a warning sign ({@link NoticeBox}). */
    private static void errorBox(BufferedImage canvas, Rectangle bounds, RenderContext ctx, String detail) {
        Graphics2D g = graphics(canvas, ctx);
        try {
            NoticeBox.paint(g, bounds, ctx, CoreMessages.get(ctx.locale(), "render.widgetError.title"), detail);
        } finally {
            g.dispose();
        }
    }
}
