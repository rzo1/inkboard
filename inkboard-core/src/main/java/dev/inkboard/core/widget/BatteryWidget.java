package dev.inkboard.core.widget;

import dev.inkboard.core.render.CoreMessages;
import dev.inkboard.core.target.TelemetryPolicy;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.spi.render.TextPainter.Align;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.awt.BasicStroke;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.OptionalInt;

/**
 * Battery indicator: a battery symbol filled according to the level the device reported with its
 * last request (the same stored telemetry as the footer and the target status), optionally the
 * percentage and the time of the last fetch. Charging is a lightning bolt in the symbol; a low battery
 * (the target status' threshold) gets a "!" in the symbol and the percentage as an inverted badge.
 */
@ApplicationScoped
public class BatteryWidget implements WidgetType {

    public static final String ID = "core.battery";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return CoreMessages.text("widget.battery.name");
    }

    @Override
    public ConfigSchema configSchema() {
        return ConfigSchema.builder()
                .bool("showPercent", CoreMessages.text("widget.battery.showPercent"), true)
                .bool("showLastSeen", CoreMessages.text("widget.battery.showLastSeen"), false)
                .build();
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(2, 1);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(3, 1);
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        OptionalInt level = ctx.batteryLevel();
        boolean charging = level.isPresent() && ctx.charging().orElse(false);
        boolean low = level.isPresent() && level.getAsInt() <= TelemetryPolicy.BATTERY_LOW_PERCENT;
        boolean showLastSeen = config.getBoolean("showLastSeen");
        int rowHeight = showLastSeen ? bounds.height * 3 / 5 : bounds.height;

        // symbol: body with a 2:1 aspect ratio and a small terminal on the right
        int bodyHeight = Math.max(8, Math.min(rowHeight * 7 / 10, ctx.px(60)));
        int bodyWidth = Math.min(bodyHeight * 2, Math.max(8, bounds.width / 2));
        int x = bounds.x;
        int y = bounds.y + (rowHeight - bodyHeight) / 2;
        int line = Math.max(2, bodyHeight / 10);
        g.setColor(ctx.palette().black());
        g.setStroke(new BasicStroke(line));
        g.drawRoundRect(x + line / 2, y + line / 2, bodyWidth - line, bodyHeight - line, line * 2, line * 2);
        int terminal = Math.max(2, bodyWidth / 12);
        g.fillRect(x + bodyWidth, y + bodyHeight / 4, terminal, bodyHeight / 2);
        Rectangle inside = new Rectangle(x + line * 2, y + line * 2, bodyWidth - 4 * line, bodyHeight - 4 * line);
        if (level.isPresent()) {
            int filled = Math.round(inside.width * level.getAsInt() / 100f);
            // a low battery (same threshold as the target status) is drawn lighter, like the usual "low" marker
            g.setColor(low ? ctx.palette().medium() : ctx.palette().black());
            g.fillRect(inside.x, inside.y, Math.max(level.getAsInt() > 0 ? 1 : 0, filled), inside.height);
        }
        if (charging) {
            paintBolt(g, inside, low ? ctx.palette().black() : null, ctx);
        } else if (low) {
            paintExclamation(g, inside, ctx);
        }

        int textX = x + bodyWidth + terminal + ctx.px(14);
        int textWidth = bounds.x + bounds.width - textX;
        if (config.getBoolean("showPercent") && textWidth > ctx.px(20)) {
            // charging is the bolt in the symbol, so the number keeps its size
            String text = level.isPresent() ? level.getAsInt() + " %"
                    : CoreMessages.get(ctx.locale(), "widget.battery.unknown");
            float minSize = Math.min(ctx.px(20), bodyHeight * 0.8f);
            // the badge of a low battery needs its padding on both sides
            int badgePad = low ? Math.max(2, Math.round(bodyHeight * 0.8f / 5)) : 0;
            Font font = TextPainter.fit(g, ctx.fonts().bold(1f), text, textWidth - 2 * badgePad, bodyHeight * 0.8f,
                    minSize);
            g.setFont(font);
            FontMetrics metrics = g.getFontMetrics();
            int baseline = bounds.y + (rowHeight + metrics.getAscent() - metrics.getDescent()) / 2;
            if (low) {
                // inverted badge: white on black, so a low battery stands out on the whole page
                int padX = badgePad;
                String shown = TextPainter.ellipsize(text, metrics, textWidth - 2 * padX);
                int badgeWidth = TextPainter.width(metrics, shown) + 2 * padX;
                int badgeTop = baseline - metrics.getAscent() + metrics.getDescent() / 2;
                int badgeHeight = metrics.getAscent();
                int arc = Math.max(4, badgeHeight / 3);
                g.setColor(ctx.palette().black());
                g.fillRoundRect(textX, badgeTop - padX / 2, badgeWidth, badgeHeight + padX, arc, arc);
                g.setColor(ctx.palette().white());
                TextPainter.drawString(g, shown, textX + padX, baseline);
            } else {
                g.setColor(level.isPresent() ? ctx.palette().black() : ctx.palette().dark());
                TextPainter.drawLine(g, TextPainter.ellipsize(text, metrics, textWidth), textX, baseline, textWidth,
                        Align.LEFT);
            }
        }

        if (showLastSeen) {
            String text = ctx.lastSeen()
                    .map(seen -> CoreMessages.get(ctx.locale(), "widget.battery.lastSeen",
                            lastSeen(seen.atZone(ctx.zone()), ctx)))
                    .orElseGet(() -> CoreMessages.get(ctx.locale(), "widget.battery.neverSeen"));
            Rectangle row = new Rectangle(bounds.x, bounds.y + rowHeight, bounds.width, bounds.height - rowHeight);
            float maxSize = Math.min(row.height * 0.7f, ctx.px(30));
            g.setFont(TextPainter.fit(g, ctx.fonts().regular(1f), text, row.width, maxSize,
                    Math.min(maxSize, ctx.px(16))));
            g.setColor(ctx.palette().dark());
            FontMetrics metrics = g.getFontMetrics();
            TextPainter.drawLine(g, TextPainter.ellipsize(text, metrics, row.width), row.x,
                    row.y + (row.height + metrics.getAscent() - metrics.getDescent()) / 2, row.width, Align.LEFT);
        }
    }

    /** A bold "!" in the middle of the battery body: the low-battery sign, readable without the number. */
    private static void paintExclamation(Graphics2D g, Rectangle inside, RenderContext ctx) {
        if (inside.width < 4 || inside.height < 6) {
            return;
        }
        int height = inside.height;
        int bar = Math.max(2, height / 5);
        int cx = inside.x + inside.width / 2;
        g.setColor(ctx.palette().black());
        g.fillRoundRect(cx - bar / 2, inside.y, bar, height * 3 / 5, bar, bar);
        g.fillOval(cx - bar / 2, inside.y + height - bar, bar, bar);
    }

    /**
     * A lightning bolt over the middle of the battery body (charging): white with a black edge on the fill, so
     * it reads on any level. {@code ink} forces the bolt to that color (low battery: black on the light fill).
     */
    private static void paintBolt(Graphics2D g, Rectangle inside, java.awt.Color ink, RenderContext ctx) {
        if (inside.width < 6 || inside.height < 6) {
            return;
        }
        int h = inside.height;
        int w = Math.min(inside.width, h * 3 / 4);
        int left = inside.x + (inside.width - w) / 2;
        int top = inside.y;
        java.awt.Polygon bolt = new java.awt.Polygon(
                new int[] {left + w * 6 / 10, left, left + w * 45 / 100, left + w * 35 / 100, left + w,
                        left + w * 55 / 100},
                new int[] {top, top + h * 6 / 10, top + h * 6 / 10, top + h, top + h * 4 / 10, top + h * 4 / 10},
                6);
        java.awt.Stroke stroke = g.getStroke();
        if (ink != null) {
            g.setColor(ink);
            g.fill(bolt);
        } else {
            g.setColor(ctx.palette().white());
            g.fill(bolt);
            g.setColor(ctx.palette().black());
            g.setStroke(new BasicStroke(Math.max(1, h / 12f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(bolt);
        }
        g.setStroke(stroke);
    }

    /** Time only for today, date and time otherwise. */
    private static String lastSeen(ZonedDateTime seen, RenderContext ctx) {
        DateTimeFormatter format = seen.toLocalDate().equals(ctx.today())
                ? DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
                : DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT);
        return format.withLocale(ctx.locale()).format(seen).replace(' ', ' ').replace(' ', ' ');
    }
}
