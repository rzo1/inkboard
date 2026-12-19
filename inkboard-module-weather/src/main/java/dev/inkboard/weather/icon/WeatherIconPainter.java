package dev.inkboard.weather.icon;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.List;
import java.util.Objects;

/**
 * Draws the weather icons as Java2D vector graphics: no image files, no fonts.
 *
 * <p>Every icon is designed in a 100 x 100 unit square, centred in the bounds and scaled to the smaller side.
 * Only the five tones of {@link #PALETTE} are used; they are exact levels of a 16-gray display
 * (multiples of 17), so fills survive quantization unchanged and only anti-aliased edges produce
 * in-between values. Outlines are black and at least 2 px wide, strokes are pixel-normalized
 * ({@code STROKE_NORMALIZE}), so the icons stay legible at 32 px.
 *
 * <p>The painter draws only inside {@code bounds} (it clips), never paints a background, and leaves the
 * {@link Graphics2D} state unchanged.
 */
public final class WeatherIconPainter {

    /** Black, outlines and rain. */
    public static final Color INK = gray(0);
    /** Dark gray (level 4 of 15): rain and thunder clouds. */
    public static final Color DARK = gray(68);
    /** Middle gray (level 8 of 15): moon, hail cloud, front overcast cloud. */
    public static final Color MID = gray(136);
    /** Light gray (level 12 of 15): sun disc, ordinary clouds. */
    public static final Color LIGHT = gray(204);
    /** White: clouds in front of the sun or moon, hailstones. */
    public static final Color PAPER = gray(255);
    /** All tones the painter uses. */
    public static final List<Color> PALETTE = List.of(INK, DARK, MID, LIGHT, PAPER);

    private static final double UNITS = 100.0;
    /** Outline width in design units (5.8 px at 128 px; below about 44 px the 2 px minimum applies). */
    private static final double STROKE_UNITS = 4.5;
    /** Lower bound for the outline width in device pixels. */
    private static final double MIN_STROKE_PX = 2.0;

    private WeatherIconPainter() {
    }

    /** Paints {@code icon} into {@code bounds}. Empty bounds paint nothing. */
    public static void paint(Graphics2D g, Rectangle bounds, WeatherIcon icon) {
        Objects.requireNonNull(g, "g");
        Objects.requireNonNull(bounds, "bounds");
        Objects.requireNonNull(icon, "icon");
        if (bounds.width <= 0 || bounds.height <= 0) {
            return;
        }
        Graphics2D clipped = (Graphics2D) g.create();
        try {
            clipped.clip(bounds);
            paintUnclipped(clipped, bounds, icon);
        } finally {
            clipped.dispose();
        }
    }

    /** Same as {@link #paint} without the safety clip; package-private so tests can verify the geometry itself. */
    static void paintUnclipped(Graphics2D target, Rectangle bounds, WeatherIcon icon) {
        Graphics2D g = (Graphics2D) target.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_NORMALIZE);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            double side = Math.min(bounds.width, bounds.height);
            double scale = side / UNITS;
            g.translate(bounds.x + (bounds.width - side) / 2.0, bounds.y + (bounds.height - side) / 2.0);
            g.scale(scale, scale);
            new Pen(g, Math.max(STROKE_UNITS, MIN_STROKE_PX / scale)).draw(icon);
        } finally {
            g.dispose();
        }
    }

    private static Color gray(int v) {
        return new Color(v, v, v);
    }

    /** Drawing primitives in design units. */
    private record Pen(Graphics2D g, double sw) {

        void draw(WeatherIcon icon) {
            switch (icon) {
                case CLEAR_DAY -> sun(50, 50, 20);
                case CLEAR_NIGHT -> {
                    moon(46, 54, 30);
                    star(76, 22, 8);
                    star(86, 46, 5.5);
                }
                case MOSTLY_CLEAR_DAY -> {
                    sun(42, 40, 17);
                    cloud(42, 60, 50, PAPER);
                }
                case MOSTLY_CLEAR_NIGHT -> {
                    moon(40, 40, 25);
                    star(82, 20, 7);
                    cloud(42, 60, 50, PAPER);
                }
                case PARTLY_CLOUDY_DAY -> {
                    sun(36, 36, 15);
                    cloud(18, 44, 76, PAPER);
                }
                case PARTLY_CLOUDY_NIGHT -> {
                    moon(34, 34, 22);
                    cloud(18, 44, 76, PAPER);
                }
                case CLOUDY -> cloud(6, 24, 88, LIGHT);
                case OVERCAST -> {
                    cloud(22, 14, 72, DARK);
                    cloud(6, 40, 74, MID);
                }
                case FOG -> {
                    cloud(14, 8, 72, LIGHT);
                    fogLine(12, 70, 63, INK);
                    fogLine(26, 88, 75, DARK);
                    fogLine(12, 76, 87, INK);
                }
                case DRIZZLE -> {
                    precipitationCloud(LIGHT);
                    double[][] dots = {{28, 68}, {50, 68}, {72, 68}, {39, 84}, {61, 84}};
                    for (double[] d : dots) {
                        line(d[0], d[1], d[0] - 1.5, d[1] + 4, sw * 1.1, INK);
                    }
                }
                case RAIN_LIGHT -> {
                    precipitationCloud(LIGHT);
                    for (double x : new double[] {34, 54, 74}) {
                        line(x, 64, x - 6, 82, sw, INK);
                    }
                }
                case RAIN_HEAVY -> {
                    precipitationCloud(DARK);
                    for (double x : new double[] {24, 40, 56, 72, 88}) {
                        line(x, 62, x - 9, 92, sw * 1.15, INK);
                    }
                }
                case SHOWERS_DAY, SHOWERS_NIGHT -> {
                    showerBackground(icon.isNight());
                    for (double x : new double[] {44, 62, 80}) {
                        line(x, 75, x - 5, 91, sw, INK);
                    }
                }
                case SLEET -> {
                    precipitationCloud(LIGHT);
                    line(28, 64, 23, 82, sw, INK);
                    flake(50, 79, 9);
                    line(76, 64, 71, 82, sw, INK);
                }
                case SNOW -> {
                    precipitationCloud(LIGHT);
                    flake(29, 72, 8);
                    flake(71, 72, 8);
                    flake(50, 86, 8);
                }
                case SNOW_SHOWERS_DAY, SNOW_SHOWERS_NIGHT -> {
                    showerBackground(icon.isNight());
                    flake(46, 83, 8);
                    flake(74, 83, 8);
                }
                case THUNDERSTORM -> {
                    precipitationCloud(DARK);
                    line(26, 64, 21, 80, sw, INK);
                    line(84, 64, 79, 80, sw, INK);
                    bolt();
                }
                case HAIL -> {
                    precipitationCloud(MID);
                    double[][] stones = {{30, 70}, {52, 70}, {74, 70}, {41, 87}, {63, 87}};
                    for (double[] s : stones) {
                        fillAndOutline(new Ellipse2D.Double(s[0] - 5, s[1] - 5, 10, 10), PAPER, sw * 0.8);
                    }
                }
            }
        }

        private void precipitationCloud(Color fill) {
            cloud(8, 6, 84, fill);
        }

        private void showerBackground(boolean night) {
            if (night) {
                moon(30, 30, 19);
            } else {
                sun(31, 31, 13);
            }
            cloud(22, 24, 74, PAPER);
        }

        /** Sun: light disc with black outline and eight rays. */
        private void sun(double cx, double cy, double r) {
            for (int i = 0; i < 8; i++) {
                double a = Math.PI / 4 * i;
                double cos = Math.cos(a);
                double sin = Math.sin(a);
                line(cx + cos * r * 1.45, cy + sin * r * 1.45, cx + cos * r * 1.95, cy + sin * r * 1.95, sw, INK);
            }
            fillAndOutline(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r), LIGHT, sw);
        }

        /** Crescent moon opening to the upper right. */
        private void moon(double cx, double cy, double r) {
            Area crescent = new Area(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
            double cut = r * 0.86;
            double ox = cx + r * 0.48;
            double oy = cy - r * 0.36;
            crescent.subtract(new Area(new Ellipse2D.Double(ox - cut, oy - cut, 2 * cut, 2 * cut)));
            fillAndOutline(crescent, MID, sw);
        }

        /** Four-pointed star, filled black. */
        private void star(double cx, double cy, double s) {
            Path2D.Double p = new Path2D.Double();
            double k = s * 0.28;
            p.moveTo(cx, cy - s);
            p.lineTo(cx + k, cy - k);
            p.lineTo(cx + s, cy);
            p.lineTo(cx + k, cy + k);
            p.lineTo(cx, cy + s);
            p.lineTo(cx - k, cy + k);
            p.lineTo(cx - s, cy);
            p.lineTo(cx - k, cy - k);
            p.closePath();
            g.setColor(INK);
            g.fill(p);
        }

        /**
         * Cloud with its top-left corner at (x, y), {@code width} wide and 0.6 * width high; filled with
         * {@code fill} (which also hides what is behind it) and outlined in black.
         */
        private void cloud(double x, double y, double width, Color fill) {
            double k = width / 100.0;
            // the outline is the union of the parts grown by the pen width, filled black, with the union of the
            // parts filled on top: no stroked path, so no slivers where two arcs of the union meet at a corner
            // (half the pen outside, half inside the design outline, like a stroke centred on it)
            double half = sw / 2 / k;
            Area ink = cloudShape(half);
            Area body = cloudShape(-half);
            AffineTransform t = new AffineTransform();
            t.translate(x, y);
            t.scale(k, k);
            g.setColor(INK);
            g.fill(ink.createTransformedArea(t));
            g.setColor(fill);
            g.fill(body.createTransformedArea(t));
        }

        /**
         * The cloud in its 100-unit design box (a rounded base and three bumps), every part grown by {@code d}
         * units: the union of the grown parts is the cloud's outline offset by {@code d}.
         */
        private static Area cloudShape(double d) {
            Area a = new Area(new RoundRectangle2D.Double(-d, 30 - d, 98 + 2 * d, 30 + 2 * d, 30 + 2 * d,
                    30 + 2 * d));
            a.add(circle(28, 36, 20 + d));
            a.add(circle(55, 26, 26 + d));
            a.add(circle(80, 40, 18 + d));
            return a;
        }

        private static Area circle(double cx, double cy, double r) {
            return new Area(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
        }

        /** Snowflake: three crossing lines (six arms) of half-length {@code r}. */
        private void flake(double cx, double cy, double r) {
            for (int i = 0; i < 3; i++) {
                double a = Math.PI / 2 + Math.PI / 3 * i;
                double dx = Math.cos(a) * r;
                double dy = Math.sin(a) * r;
                line(cx - dx, cy - dy, cx + dx, cy + dy, sw * 0.8, INK);
            }
        }

        private void fogLine(double x1, double x2, double y, Color color) {
            line(x1, y, x2, y, sw * 1.3, color);
        }

        private void bolt() {
            Path2D.Double p = new Path2D.Double();
            p.moveTo(60, 56);
            p.lineTo(38, 80);
            p.lineTo(51, 80);
            p.lineTo(42, 96);
            p.lineTo(70, 70);
            p.lineTo(56, 70);
            p.lineTo(66, 56);
            p.closePath();
            g.setColor(INK);
            g.fill(p);
        }

        private void line(double x1, double y1, double x2, double y2, double width, Color color) {
            g.setColor(color);
            g.setStroke(new BasicStroke((float) width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(new Line2D.Double(x1, y1, x2, y2));
        }

        private void fillAndOutline(Shape shape, Color fill, double width) {
            g.setColor(fill);
            g.fill(shape);
            g.setColor(INK);
            g.setStroke(new BasicStroke((float) width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(shape);
        }
    }
}
