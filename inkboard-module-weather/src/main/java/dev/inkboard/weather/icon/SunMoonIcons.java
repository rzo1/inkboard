package dev.inkboard.weather.icon;

import dev.inkboard.spi.render.GrayPalette;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.Arc2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;

/**
 * Self-drawn Java2D icons of the {@code weather.sunmoon} widget: the moon's phase and the rise/set glyph. Only
 * tones of the target's palette, solid fills and strokes, so they stay crisp after quantization to 16 grays.
 */
public final class SunMoonIcons {

    /** Below this illuminated fraction the moon is drawn dark (new), above {@code 1 - } it is drawn full. */
    static final double EMPTY_OR_FULL = 0.005;

    private SunMoonIcons() {
    }

    /**
     * The moon's disc with its lit part: dark gray disc, the lit part white, black outline. The terminator is the
     * projection of the day/night circle, a half ellipse with the horizontal semi-axis {@code r · |1 - 2k|}: the
     * lit part is the bright half disc minus that half ellipse while the fraction {@code k} is below one half
     * (crescent), plus it above (gibbous); this keeps the lit area exactly {@code k · πr²}.
     *
     * <p>Seen from the northern hemisphere the waxing moon is lit on the right ("D" shape), the waning moon on the
     * left; from the southern hemisphere it is the mirror image.
     *
     * @param fraction illuminated fraction 0..1
     * @param waxing   whether the moon is waxing
     * @param southern whether the observer is in the southern hemisphere
     */
    public static void paintMoon(Graphics2D g, Rectangle square, double fraction, boolean waxing, boolean southern,
            GrayPalette palette) {
        int size = Math.min(square.width, square.height);
        if (size < 4) {
            return;
        }
        float stroke = Math.max(1f, size / 28f);
        double r = size / 2.0 - stroke;
        double cx = square.x + square.width / 2.0;
        double cy = square.y + square.height / 2.0;
        Ellipse2D disc = new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r);
        g.setColor(palette.shade(0.3));
        g.fill(disc);
        g.setColor(palette.white());
        g.fill(litPart(cx, cy, r, fraction, waxing != southern));
        g.setColor(palette.black());
        g.setStroke(new BasicStroke(stroke));
        g.draw(disc);
    }

    /** The lit part of a disc; {@code litRight}: the bright limb is on the right. */
    static Shape litPart(double cx, double cy, double r, double fraction, boolean litRight) {
        Ellipse2D disc = new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r);
        if (fraction <= EMPTY_OR_FULL) {
            return new Area();
        }
        if (fraction >= 1 - EMPTY_OR_FULL) {
            return disc;
        }
        Area half = new Area(disc);
        half.intersect(new Area(litRight ? new Rectangle2D.Double(cx, cy - r - 1, r + 1, 2 * r + 2)
                : new Rectangle2D.Double(cx - r - 1, cy - r - 1, r + 1, 2 * r + 2)));
        double a = r * Math.abs(1 - 2 * fraction);
        Area terminator = new Area(new Ellipse2D.Double(cx - a, cy - r, 2 * a, 2 * r));
        if (fraction >= 0.5) {
            half.add(terminator);
        } else {
            half.subtract(terminator);
        }
        return half;
    }

    /**
     * Rise/set glyph: a half disc on a horizon line with an arrow above it, pointing up for a rise, down for a
     * set. The sun's disc is light with short rays, the moon's disc is medium gray without rays.
     */
    public static void paintRiseSet(Graphics2D g, Rectangle square, boolean rising, boolean moon,
            GrayPalette palette) {
        int size = Math.min(square.width, square.height);
        if (size < 6) {
            return;
        }
        double x = square.x + (square.width - size) / 2.0;
        double y = square.y + (square.height - size) / 2.0;
        float stroke = Math.max(1f, size / 14f);
        double horizon = y + size * 0.82;
        double cx = x + size / 2.0;
        double r = size * 0.27;
        g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Arc2D half = new Arc2D.Double(cx - r, horizon - r, 2 * r, 2 * r, 0, 180, Arc2D.CHORD);
        g.setColor(moon ? palette.medium() : palette.light());
        g.fill(half);
        g.setColor(palette.black());
        g.draw(new Arc2D.Double(cx - r, horizon - r, 2 * r, 2 * r, 0, 180, Arc2D.OPEN));
        if (!moon) {
            // two rays left and right; the arrow stands in place of the top one
            for (int angle : new int[] {25, 155}) {
                double rad = Math.toRadians(angle);
                double inner = r + stroke * 1.6;
                double outer = r + stroke * 1.6 + size * 0.09;
                g.draw(new Line2D.Double(cx + inner * Math.cos(rad), horizon - inner * Math.sin(rad),
                        cx + outer * Math.cos(rad), horizon - outer * Math.sin(rad)));
            }
        }
        g.draw(new Line2D.Double(x + stroke, horizon, x + size - stroke, horizon));
        // the arrow above the disc
        double top = y + stroke;
        double bottom = horizon - r - stroke * 1.8;
        double head = Math.max(2, size * 0.14);
        g.draw(new Line2D.Double(cx, top, cx, bottom));
        Path2D arrow = new Path2D.Double();
        if (rising) {
            arrow.moveTo(cx - head, top + head);
            arrow.lineTo(cx, top);
            arrow.lineTo(cx + head, top + head);
        } else {
            arrow.moveTo(cx - head, bottom - head);
            arrow.lineTo(cx, bottom);
            arrow.lineTo(cx + head, bottom - head);
        }
        g.draw(arrow);
    }
}
