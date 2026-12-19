package dev.inkboard.spi.render;

import dev.inkboard.spi.render.TextPainter.Align;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.geom.Ellipse2D;
import java.util.List;

/**
 * The one notice box of every widget, in two kinds:
 * <ul>
 * <li>{@link #paint error}: a dashed frame with a warning sign, a bold title and a detail text. The core draws it
 * in place of a widget that failed; widgets draw it themselves when their data source failed and there is nothing
 * to show ("Kalender nicht erreichbar", "Keine Wetterdaten").</li>
 * <li>{@link #paintInfo info}: the same layout with a calm solid frame and an "i" sign, for states that are not
 * errors: nothing set up yet, nothing matches the configuration, the first fetch is still running.</li>
 * </ul>
 * Fonts and sign scale down with the box (never below a legible minimum), so a small widget shows the same box.
 * Long words are hyphenated in the target's language.
 *
 * <p>Restores the graphics state it changes.
 */
public final class NoticeBox {

    /** The two looks. */
    public enum Kind {
        /** Something failed: dashed frame, warning triangle. */
        ERROR,
        /** Nothing to show, but nothing is broken: solid frame, "i" in a circle. */
        INFO
    }

    private NoticeBox() {
    }

    /**
     * Clears {@code bounds} to white and draws an error box into it.
     *
     * @param title  short headline, for example "Widget nicht verfügbar"
     * @param detail explanation, wrapped; may be empty
     */
    public static void paint(Graphics2D g, Rectangle bounds, RenderContext ctx, String title, String detail) {
        paint(g, bounds, ctx, Kind.ERROR, title, detail);
    }

    /** Clears {@code bounds} to white and draws an info box (not an error) into it. */
    public static void paintInfo(Graphics2D g, Rectangle bounds, RenderContext ctx, String title, String detail) {
        paint(g, bounds, ctx, Kind.INFO, title, detail);
    }

    /** Clears {@code bounds} to white and draws a box of the given kind into it. */
    public static void paint(Graphics2D g, Rectangle bounds, RenderContext ctx, Kind kind, String title,
            String detail) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.clip(bounds);
            g2.setColor(ctx.palette().white());
            g2.fill(bounds);
            int line = Math.max(2, ctx.px(3));
            if (kind == Kind.ERROR) {
                g2.setColor(ctx.palette().dark());
                g2.setStroke(new BasicStroke(line, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                        new float[] {ctx.px(14), ctx.px(8)}, 0f));
                g2.drawRect(bounds.x + line, bounds.y + line, bounds.width - 2 * line, bounds.height - 2 * line);
            } else {
                g2.setColor(ctx.palette().medium());
                g2.setStroke(new BasicStroke(line));
                int arc = ctx.px(16);
                g2.drawRoundRect(bounds.x + line, bounds.y + line, bounds.width - 2 * line - 1,
                        bounds.height - 2 * line - 1, arc, arc);
            }

            // sizes: the full look from about 120 px height on, smaller in flat boxes, never below legible
            int pad = Math.max(ctx.px(8), Math.min(ctx.px(16), bounds.height / 8));
            Rectangle inner = new Rectangle(bounds.x + pad, bounds.y + pad, bounds.width - 2 * pad,
                    bounds.height - 2 * pad);
            if (inner.width < 8 || inner.height < 8) {
                return;
            }
            // a flat box (two text rows) still shows the title and one line of detail
            float titleSize = Math.max(ctx.px(18), Math.min(ctx.px(26), inner.height / 2.6f));
            float detailSize = Math.max(ctx.px(15), Math.min(ctx.px(22), titleSize * 0.85f));
            int sign = Math.max(ctx.px(20), Math.min(ctx.px(56), Math.min(inner.height - pad, inner.height * 3 / 4)));
            if (inner.width > sign * 3 && inner.height >= sign) {
                int sx = inner.x;
                int sy = inner.y + (Math.min(inner.height, sign * 2) - sign) / 2;
                if (kind == Kind.ERROR) {
                    g2.setStroke(new BasicStroke(line));
                    g2.setColor(ctx.palette().black());
                    g2.draw(new Polygon(new int[] {sx, sx + sign / 2, sx + sign},
                            new int[] {sy + sign, sy, sy + sign}, 3));
                    g2.fillRect(sx + sign / 2 - line / 2, sy + sign * 2 / 5, line, sign * 3 / 10);
                    g2.fillRect(sx + sign / 2 - line / 2, sy + sign * 4 / 5, line, line);
                } else {
                    paintInfoSign(g2, sx, sy, sign, ctx);
                }
                inner = new Rectangle(inner.x + sign + pad, inner.y, inner.width - sign - pad, inner.height);
            }
            g2.setColor(ctx.palette().black());
            g2.setFont(ctx.fonts().bold(titleSize));
            List<String> lines = TextPainter.wrap(title, g2.getFontMetrics(), inner.width, ctx.locale());
            int y = TextPainter.drawLines(g2, lines, inner, Align.LEFT);
            if (detail != null && !detail.isBlank()) {
                g2.setFont(ctx.fonts().regular(detailSize));
                g2.setColor(ctx.palette().dark());
                Rectangle rest = new Rectangle(inner.x, y, inner.width, inner.y + inner.height - y);
                TextPainter.drawLines(g2, TextPainter.wrap(detail, g2.getFontMetrics(), rest.width, ctx.locale()),
                        rest, Align.LEFT);
            }
        } finally {
            g2.dispose();
        }
    }

    /**
     * The warning triangle with "!" strictly inside the square {@code (x, y, size, size)}, in black: the outline
     * is inset by half the pen width plus one pixel, round joins. Also for widgets' own stale markers ("⚠ Stand
     * 06:07"), so every warning looks the same. Restores the stroke and color.
     */
    public static void paintWarningSign(Graphics2D g, int x, int y, int size, RenderContext ctx) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            int line = Math.max(1, Math.min(ctx.px(3), size / 9));
            int inset = line / 2 + 1;
            g2.setColor(ctx.palette().black());
            g2.setStroke(new BasicStroke(line, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(new Polygon(new int[] {x + inset, x + size / 2, x + size - inset},
                    new int[] {y + size - inset, y + inset, y + size - inset}, 3));
            int bar = Math.max(1, line);
            g2.fillRect(x + size / 2 - bar / 2, y + size * 2 / 5, bar, size * 3 / 10);
            g2.fillRect(x + size / 2 - bar / 2, y + size * 4 / 5 - bar / 2, bar, bar);
        } finally {
            g2.dispose();
        }
    }

    /** "i" in a circle inside the square {@code (x, y, size, size)}, dark gray. */
    public static void paintInfoSign(Graphics2D g, int x, int y, int size, RenderContext ctx) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            int line = Math.max(1, Math.min(ctx.px(3), size / 9));
            double inset = line / 2.0 + 1;
            g2.setColor(ctx.palette().dark());
            g2.setStroke(new BasicStroke(line));
            g2.draw(new Ellipse2D.Double(x + inset, y + inset, size - 2 * inset, size - 2 * inset));
            int bar = Math.max(2, line);
            g2.fillRect(x + size / 2 - bar / 2, y + size * 9 / 20, bar, size * 3 / 10);
            g2.fillRect(x + size / 2 - bar / 2, y + size * 5 / 20, bar, bar);
        } finally {
            g2.dispose();
        }
    }
}
