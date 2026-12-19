package dev.inkboard.waste.widget;

import dev.inkboard.spi.render.GrayPalette;
import dev.inkboard.waste.type.WasteType;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;

/**
 * Self-drawn Java2D icons of the waste types, made to stay apart on a 16-gray e-ink display: each type differs by
 * <em>shape and fill pattern</em>, never by color alone.
 *
 * <ul>
 *   <li>Restmüll: wheelie bin, solid black.</li>
 *   <li>Biomüll: wheelie bin, medium gray with a white leaf.</li>
 *   <li>Papier: wheelie bin, white with three stacked sheets (dark lines).</li>
 *   <li>Gelber Sack: tied bag, light gray with diagonal hatching.</li>
 *   <li>Glas: bottle, white with a dark cap and a highlight stripe.</li>
 *   <li>Sperrmüll: armchair, dark gray.</li>
 *   <li>Grünschnitt: fir tree, light gray crown in tiers, dark trunk.</li>
 *   <li>Schadstoffe: warning diamond with "!", white inside a black frame.</li>
 *   <li>Sonstiges: wheelie bin outline, white with a dark "?" made of a hook and a dot.</li>
 * </ul>
 * Every icon is drawn into the square {@code (x, y, size, size)} with a black outline whose width scales with the
 * size. Deterministic (no fonts, no randomness). Restores the graphics state it changes.
 */
public final class WasteIcons {

    private WasteIcons() {
    }

    public static void paint(Graphics2D g, WasteType type, int x, int y, int size, GrayPalette palette) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.translate(x, y);
            double s = size;
            float line = (float) Math.max(1.5, s / 16.0);
            g2.setStroke(new BasicStroke(line, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (type) {
                case RESIDUAL -> bin(g2, s, palette.black(), palette.black(), palette);
                case ORGANIC -> {
                    bin(g2, s, palette.shade(0.47), palette.dark(), palette);
                    leaf(g2, s, palette);
                }
                case PAPER -> {
                    bin(g2, s, palette.white(), palette.dark(), palette);
                    sheets(g2, s, palette.dark(), line);
                }
                case PACKAGING -> bag(g2, s, palette, line);
                case GLASS -> bottle(g2, s, palette, line);
                case BULKY -> armchair(g2, s, palette);
                case GREEN -> tree(g2, s, palette);
                case HAZARDOUS -> diamond(g2, s, palette, line);
                case OTHER -> {
                    bin(g2, s, palette.white(), palette.white(), palette);
                    question(g2, s, palette.dark(), line);
                }
                default -> throw new IllegalStateException("Unknown type " + type);
            }
        } finally {
            g2.dispose();
        }
    }

    private static void fillAndOutline(Graphics2D g, Shape shape, Color fill, Color outline) {
        g.setColor(fill);
        g.fill(shape);
        g.setColor(outline);
        g.draw(shape);
    }

    /** Body of the wheelie bin (tapered), shared by the bins. */
    private static Shape binBody(double s) {
        Path2D body = new Path2D.Double();
        body.moveTo(s * 0.22, s * 0.30);
        body.lineTo(s * 0.78, s * 0.30);
        body.lineTo(s * 0.72, s * 0.86);
        body.lineTo(s * 0.28, s * 0.86);
        body.closePath();
        return body;
    }

    private static void bin(Graphics2D g, double s, Color body, Color lid, GrayPalette palette) {
        Color outline = palette.black();
        // handle behind the lid
        g.setColor(outline);
        g.draw(new Line2D.Double(s * 0.40, s * 0.12, s * 0.60, s * 0.12));
        g.draw(new Line2D.Double(s * 0.40, s * 0.12, s * 0.40, s * 0.19));
        g.draw(new Line2D.Double(s * 0.60, s * 0.12, s * 0.60, s * 0.19));
        fillAndOutline(g, binBody(s), body, outline);
        fillAndOutline(g, new RoundRectangle2D.Double(s * 0.15, s * 0.19, s * 0.70, s * 0.10, s * 0.06, s * 0.06), lid,
                outline);
        // wheels
        double wheel = s * 0.12;
        fillAndOutline(g, new Ellipse2D.Double(s * 0.26, s * 0.83, wheel, wheel), palette.white(), outline);
        fillAndOutline(g, new Ellipse2D.Double(s * 0.62, s * 0.83, wheel, wheel), palette.white(), outline);
    }

    private static void leaf(Graphics2D g, double s, GrayPalette palette) {
        Path2D leaf = new Path2D.Double();
        leaf.moveTo(s * 0.50, s * 0.38);
        leaf.curveTo(s * 0.66, s * 0.46, s * 0.64, s * 0.68, s * 0.50, s * 0.78);
        leaf.curveTo(s * 0.36, s * 0.68, s * 0.34, s * 0.46, s * 0.50, s * 0.38);
        leaf.closePath();
        g.setColor(palette.white());
        g.fill(leaf);
        g.setColor(palette.black());
        g.draw(new Line2D.Double(s * 0.50, s * 0.44, s * 0.50, s * 0.76));
    }

    private static void sheets(Graphics2D g, double s, Color color, float line) {
        g.setColor(color);
        Graphics2D thick = (Graphics2D) g.create();
        try {
            thick.setStroke(new BasicStroke(line * 1.4f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
            for (int i = 0; i < 3; i++) {
                double y = s * (0.45 + i * 0.12);
                double inset = s * (0.06 + i * 0.012);
                thick.draw(new Line2D.Double(s * 0.28 + inset, y, s * 0.72 - inset, y));
            }
        } finally {
            thick.dispose();
        }
    }

    private static void bag(Graphics2D g, double s, GrayPalette palette, float line) {
        Path2D bag = new Path2D.Double();
        bag.moveTo(s * 0.42, s * 0.30);
        bag.curveTo(s * 0.14, s * 0.40, s * 0.12, s * 0.70, s * 0.20, s * 0.86);
        bag.lineTo(s * 0.80, s * 0.86);
        bag.curveTo(s * 0.88, s * 0.70, s * 0.86, s * 0.40, s * 0.58, s * 0.30);
        bag.closePath();
        g.setColor(palette.shade(0.8));
        g.fill(bag);
        // diagonal hatching inside the bag
        Graphics2D hatch = (Graphics2D) g.create();
        try {
            hatch.clip(bag);
            hatch.setColor(palette.shade(0.35));
            hatch.setStroke(new BasicStroke(Math.max(1f, line * 0.8f)));
            for (double d = -s; d < s * 2; d += s * 0.14) {
                hatch.draw(new Line2D.Double(d, s, d + s, 0));
            }
        } finally {
            hatch.dispose();
        }
        g.setColor(palette.black());
        g.draw(bag);
        // tied neck with two ears
        Path2D ears = new Path2D.Double();
        ears.moveTo(s * 0.50, s * 0.28);
        ears.curveTo(s * 0.36, s * 0.10, s * 0.26, s * 0.20, s * 0.50, s * 0.28);
        ears.moveTo(s * 0.50, s * 0.28);
        ears.curveTo(s * 0.64, s * 0.10, s * 0.74, s * 0.20, s * 0.50, s * 0.28);
        g.setColor(palette.shade(0.8));
        g.fill(ears);
        g.setColor(palette.black());
        g.draw(ears);
        g.fill(new Rectangle2D.Double(s * 0.44, s * 0.26, s * 0.12, s * 0.06));
    }

    private static void bottle(Graphics2D g, double s, GrayPalette palette, float line) {
        Path2D bottle = new Path2D.Double();
        bottle.moveTo(s * 0.43, s * 0.14);
        bottle.lineTo(s * 0.57, s * 0.14);
        bottle.lineTo(s * 0.57, s * 0.34);
        bottle.curveTo(s * 0.70, s * 0.40, s * 0.70, s * 0.44, s * 0.70, s * 0.50);
        bottle.lineTo(s * 0.70, s * 0.86);
        bottle.lineTo(s * 0.30, s * 0.86);
        bottle.lineTo(s * 0.30, s * 0.50);
        bottle.curveTo(s * 0.30, s * 0.44, s * 0.30, s * 0.40, s * 0.43, s * 0.34);
        bottle.closePath();
        fillAndOutline(g, bottle, palette.white(), palette.black());
        // cap
        fillAndOutline(g, new Rectangle2D.Double(s * 0.42, s * 0.08, s * 0.16, s * 0.08), palette.dark(),
                palette.black());
        // label band and highlight stripe
        Area label = new Area(new Rectangle2D.Double(s * 0.30, s * 0.58, s * 0.40, s * 0.14));
        label.intersect(new Area(bottle));
        g.setColor(palette.shade(0.6));
        g.fill(label);
        g.setColor(palette.medium());
        Graphics2D stripe = (Graphics2D) g.create();
        try {
            stripe.setStroke(new BasicStroke(line * 1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            stripe.draw(new Line2D.Double(s * 0.38, s * 0.48, s * 0.38, s * 0.54));
            stripe.draw(new Line2D.Double(s * 0.38, s * 0.76, s * 0.38, s * 0.80));
        } finally {
            stripe.dispose();
        }
        g.setColor(palette.black());
        g.draw(bottle);
    }

    private static void armchair(Graphics2D g, double s, GrayPalette palette) {
        Color fill = palette.shade(0.3);
        Color outline = palette.black();
        // backrest
        fillAndOutline(g, new RoundRectangle2D.Double(s * 0.24, s * 0.20, s * 0.52, s * 0.40, s * 0.12, s * 0.12),
                fill, outline);
        // seat
        fillAndOutline(g, new RoundRectangle2D.Double(s * 0.22, s * 0.52, s * 0.56, s * 0.18, s * 0.08, s * 0.08),
                palette.shade(0.47), outline);
        // arms
        fillAndOutline(g, new RoundRectangle2D.Double(s * 0.10, s * 0.40, s * 0.16, s * 0.34, s * 0.10, s * 0.10),
                fill, outline);
        fillAndOutline(g, new RoundRectangle2D.Double(s * 0.74, s * 0.40, s * 0.16, s * 0.34, s * 0.10, s * 0.10),
                fill, outline);
        // feet
        g.setColor(outline);
        g.fill(new Rectangle2D.Double(s * 0.16, s * 0.74, s * 0.08, s * 0.12));
        g.fill(new Rectangle2D.Double(s * 0.76, s * 0.74, s * 0.08, s * 0.12));
    }

    private static void tree(Graphics2D g, double s, GrayPalette palette) {
        Color crown = palette.shade(0.67);
        Color outline = palette.black();
        g.setColor(outline);
        g.fill(new Rectangle2D.Double(s * 0.44, s * 0.72, s * 0.12, s * 0.16));
        // tiers {top, bottom, half width}, the widest (lowest) first so the upper ones overlap it
        double[][] tiers = {{0.40, 0.76, 0.36}, {0.24, 0.58, 0.28}, {0.08, 0.40, 0.20}};
        for (double[] tier : tiers) {
            Path2D triangle = new Path2D.Double();
            triangle.moveTo(s * 0.5, s * tier[0]);
            triangle.lineTo(s * (0.5 + tier[2]), s * tier[1]);
            triangle.lineTo(s * (0.5 - tier[2]), s * tier[1]);
            triangle.closePath();
            fillAndOutline(g, triangle, crown, outline);
        }
    }

    private static void diamond(Graphics2D g, double s, GrayPalette palette, float line) {
        Path2D outer = new Path2D.Double();
        outer.moveTo(s * 0.5, s * 0.06);
        outer.lineTo(s * 0.94, s * 0.5);
        outer.lineTo(s * 0.5, s * 0.94);
        outer.lineTo(s * 0.06, s * 0.5);
        outer.closePath();
        g.setColor(palette.black());
        g.fill(outer);
        Path2D inner = new Path2D.Double();
        inner.moveTo(s * 0.5, s * 0.17);
        inner.lineTo(s * 0.83, s * 0.5);
        inner.lineTo(s * 0.5, s * 0.83);
        inner.lineTo(s * 0.17, s * 0.5);
        inner.closePath();
        g.setColor(palette.white());
        g.fill(inner);
        g.setColor(palette.black());
        double bar = Math.max(line * 1.4, s * 0.08);
        g.fill(new RoundRectangle2D.Double(s * 0.5 - bar / 2, s * 0.30, bar, s * 0.24, bar / 2, bar / 2));
        g.fill(new Ellipse2D.Double(s * 0.5 - bar / 2, s * 0.60, bar, bar));
    }

    private static void question(Graphics2D g, double s, Color color, float line) {
        Graphics2D q = (Graphics2D) g.create();
        try {
            q.setColor(color);
            q.setStroke(new BasicStroke(Math.max(line * 1.5f, (float) (s * 0.07)), BasicStroke.CAP_ROUND,
                    BasicStroke.JOIN_ROUND));
            Path2D hook = new Path2D.Double();
            hook.moveTo(s * 0.40, s * 0.46);
            hook.curveTo(s * 0.40, s * 0.36, s * 0.60, s * 0.36, s * 0.60, s * 0.46);
            hook.curveTo(s * 0.60, s * 0.54, s * 0.50, s * 0.54, s * 0.50, s * 0.64);
            q.draw(hook);
            double dot = Math.max(line * 1.5, s * 0.08);
            q.fill(new Ellipse2D.Double(s * 0.5 - dot / 2, s * 0.72, dot, dot));
        } finally {
            q.dispose();
        }
    }
}
