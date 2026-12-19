package dev.inkboard.core.render;

import dev.inkboard.spi.render.DataReport;
import dev.inkboard.spi.render.RenderContext;
import dev.inkboard.spi.render.TextPainter;
import java.awt.BasicStroke;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Draws the "last updated" footer: the render time in the target's locale and time zone
 * ("Stand: Sa 06.12. 13:52" / "Updated: Sat 06 Dec 13:52"), optionally the battery level, and a
 * stale marker ("⚠ Wetter 3 h alt") when a widget reported data older than its expected age.
 * Deterministic: everything comes from the {@link RenderContext}.
 */
final class FooterPainter {

    private FooterPainter() {
    }

    /** The main text of the footer. */
    static String text(RenderContext ctx, FooterSettings settings) {
        Locale locale = ctx.locale();
        String text = CoreMessages.get(locale, "footer.updated", time(ctx.now(), locale));
        if (settings.showBattery() && ctx.batteryLevel().isPresent()) {
            String battery = CoreMessages.get(locale, "footer.battery", Integer.toString(ctx.batteryLevel().getAsInt()));
            if (ctx.charging().orElse(false)) {
                battery += " " + CoreMessages.get(locale, "footer.charging");
            }
            text += " · " + battery;
        }
        return text;
    }

    /** {@code "Sa 06.12. 13:52"} / {@code "Sat 06 Dec 13:52"}. */
    static String time(ZonedDateTime now, Locale locale) {
        String weekday = now.getDayOfWeek().getDisplayName(TextStyle.SHORT, locale);
        if (weekday.endsWith(".")) {
            weekday = weekday.substring(0, weekday.length() - 1);
        }
        String rest = DateTimeFormatter.ofPattern(CoreMessages.get(locale, "footer.datePattern"), locale).format(now);
        return weekday + " " + rest;
    }

    /** The stale marker without the warning sign, or {@code null} if all reported data is fresh. */
    static String staleText(RenderContext ctx) {
        List<DataReport> stale = ctx.staleData();
        if (stale.isEmpty()) {
            return null;
        }
        Instant now = ctx.clock().instant();
        Locale locale = ctx.locale();
        return stale.stream()
                .map(report -> CoreMessages.get(locale, "footer.stale", report.label().get(locale),
                        age(report.age(now), locale)))
                .collect(Collectors.joining(", "));
    }

    /** {@code "45 min"}, {@code "3 h"}, {@code "2 Tg"} / {@code "2 d"}: rounded down. */
    static String age(Duration age, Locale locale) {
        long minutes = age.toMinutes();
        if (minutes < 60) {
            return CoreMessages.get(locale, "footer.age.minutes", Long.toString(Math.max(1, minutes)));
        }
        if (minutes < 48 * 60) {
            return CoreMessages.get(locale, "footer.age.hours", Long.toString(minutes / 60));
        }
        return CoreMessages.get(locale, "footer.age.days", Long.toString(age.toDays()));
    }

    static void paint(Graphics2D g, Rectangle area, RenderContext ctx, FooterSettings settings) {
        g.setClip(area);
        g.setColor(ctx.palette().white());
        g.fill(area);

        // a thin line separates the footer from the widgets
        int line = Math.max(1, area.height / 20);
        g.setColor(ctx.palette().medium());
        int lineY = settings.corner().top() ? area.y + area.height - line : area.y;
        g.fillRect(area.x, lineY, area.width, line);

        int pad = Math.max(4, area.height / 3);
        int innerLeft = area.x + pad;
        int innerRight = area.x + area.width - pad;
        g.setFont(ctx.fonts().regular(Math.max(8, Math.round(area.height * 0.5f))));
        FontMetrics metrics = g.getFontMetrics();
        int baseline = area.y + (area.height + metrics.getAscent() - metrics.getDescent()) / 2;

        String main = TextPainter.ellipsize(text(ctx, settings), metrics, innerRight - innerLeft);
        int mainWidth = metrics.stringWidth(main);
        int mainLeft = settings.corner().right() ? innerRight - mainWidth : innerLeft;
        g.setColor(ctx.palette().black());
        g.drawString(main, mainLeft, baseline);

        String stale = staleText(ctx);
        if (stale == null) {
            return;
        }
        int gap = pad;
        int sign = Math.max(6, metrics.getAscent());
        int freeLeft = settings.corner().right() ? innerLeft : mainLeft + mainWidth + gap;
        int freeRight = settings.corner().right() ? mainLeft - gap : innerRight;
        int textSpace = freeRight - freeLeft - sign - gap / 2;
        if (textSpace < sign) {
            return;
        }
        g.setFont(ctx.fonts().bold(Math.max(8, Math.round(area.height * 0.5f))));
        FontMetrics bold = g.getFontMetrics();
        String marker = TextPainter.ellipsize(stale, bold, textSpace);
        int markerWidth = sign + gap / 2 + bold.stringWidth(marker);
        // on the side opposite to the main text, so the eye finds it at a fixed place
        int left = settings.corner().right() ? freeLeft : freeRight - markerWidth;
        drawWarningSign(g, left, baseline - sign + 1, sign, ctx);
        g.setColor(ctx.palette().black());
        g.drawString(marker, left + sign + gap / 2, baseline);
    }

    /** A triangle with an exclamation mark (drawn, the bundled font has no such symbol). */
    private static void drawWarningSign(Graphics2D g, int x, int y, int size, RenderContext ctx) {
        int stroke = Math.max(1, size / 8);
        g.setColor(ctx.palette().black());
        g.setStroke(new BasicStroke(stroke));
        g.draw(new Polygon(new int[] {x, x + size / 2, x + size}, new int[] {y + size, y, y + size}, 3));
        g.fillRect(x + size / 2 - stroke / 2, y + size * 2 / 5, stroke, size * 3 / 10);
        g.fillRect(x + size / 2 - stroke / 2, y + size * 4 / 5 - stroke / 2, stroke, stroke);
    }
}
