package dev.inkboard.core.widget;

import dev.inkboard.core.render.CoreMessages;
import dev.inkboard.spi.GridSize;
import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.config.ConfigSchema;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import dev.inkboard.spi.render.TextPainter.Align;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonObject;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Locale;

/**
 * Date/clock header: the time in large digits and the date below it, in the target's locale and
 * time zone ("Sonntag, 6. Dezember 2026" / "Sunday, December 6, 2026").
 */
@ApplicationScoped
public class ClockWidget implements WidgetType {

    public static final String ID = "core.clock";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public LocalizedText name() {
        return CoreMessages.text("widget.clock.name");
    }

    @Override
    public ConfigSchema configSchema() {
        return ConfigSchema.builder()
                .bool("showTime", CoreMessages.text("widget.clock.showTime"), true)
                .bool("showDate", CoreMessages.text("widget.clock.showDate"), true)
                .bool("showWeekday", CoreMessages.text("widget.clock.showWeekday"), true)
                .select("align", CoreMessages.text("widget.clock.align"), "left", CoreMessages.alignOptions())
                .build();
    }

    @Override
    public GridSize minSize() {
        return GridSize.of(3, 1);
    }

    @Override
    public GridSize defaultSize() {
        return GridSize.of(12, 3);
    }

    @Override
    public void render(Graphics2D g, Rectangle bounds, JsonObject config, RenderContext ctx) {
        boolean showTime = config.getBoolean("showTime");
        boolean showDate = config.getBoolean("showDate");
        Align align = CoreMessages.align(config.getString("align"));
        ZonedDateTime now = ctx.now();
        String time = showTime ? time(now, ctx.locale()) : null;
        String date = showDate ? date(now, ctx.locale(), config.getBoolean("showWeekday")) : null;
        if (time == null && date == null) {
            return;
        }

        // the time gets about two thirds of the height when both are shown
        float timeSize = time == null ? 0 : bounds.height * (date == null ? 0.9f : 0.62f);
        float dateSize = date == null ? 0 : bounds.height * (time == null ? 0.6f : 0.26f);
        Font timeFont = time == null ? null
                : TextPainter.fit(g, ctx.fonts().bold(1f), time, bounds.width, timeSize, ctx.px(12));
        Font dateFont = date == null ? null
                : TextPainter.fit(g, ctx.fonts().regular(1f), date, bounds.width, Math.min(dateSize, ctx.px(64)),
                        ctx.px(12));

        int timeHeight = timeFont == null ? 0 : digitHeight(g.getFontMetrics(timeFont));
        FontMetrics dateMetrics = dateFont == null ? null : g.getFontMetrics(dateFont);
        int dateHeight = dateMetrics == null ? 0 : dateMetrics.getAscent() + dateMetrics.getDescent();
        int gap = time != null && date != null ? Math.max(ctx.px(6), bounds.height / 20) : 0;
        int y = bounds.y + Math.max(0, (bounds.height - timeHeight - gap - dateHeight) / 2);

        g.setColor(ctx.palette().black());
        if (timeFont != null) {
            g.setFont(timeFont);
            TextPainter.drawLine(g, time, bounds.x, y + timeHeight, bounds.width, align);
            y += timeHeight + gap;
        }
        if (dateFont != null) {
            g.setFont(dateFont);
            g.setColor(time == null ? ctx.palette().black() : ctx.palette().dark());
            TextPainter.drawLine(g, TextPainter.ellipsize(date, dateMetrics, bounds.width), bounds.x,
                    y + dateMetrics.getAscent(), bounds.width, align);
        }
    }

    /** Height of digits (no descender, less than the full ascent), so the time can be centered optically. */
    private static int digitHeight(FontMetrics metrics) {
        return (int) Math.ceil(metrics.getFont().createGlyphVector(metrics.getFontRenderContext(), "0")
                .getVisualBounds().getHeight()) + 2;
    }

    static String time(ZonedDateTime now, Locale locale) {
        return clean(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(now));
    }

    static String date(ZonedDateTime now, Locale locale, boolean weekday) {
        FormatStyle style = weekday ? FormatStyle.FULL : FormatStyle.LONG;
        return clean(DateTimeFormatter.ofLocalizedDate(style).withLocale(locale).format(now));
    }

    /** CLDR uses (narrow) no-break spaces in some formats; the bundled font is only asked for plain ones. */
    private static String clean(String text) {
        return text.replace(' ', ' ').replace(' ', ' ');
    }
}
