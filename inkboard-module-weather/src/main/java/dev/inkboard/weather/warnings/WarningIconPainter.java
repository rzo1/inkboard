package dev.inkboard.weather.warnings;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/**
 * Self-drawn Java2D icons of the warning hazards, one color only (black on white, or white on the black banner of
 * level 3-4 warnings), so they stay crisp in 16 grays at any size. Every icon stays inside its square.
 */
public final class WarningIconPainter {

    private WarningIconPainter() {
    }

    /**
     * @param square the icon's square (the shorter side is used, centred)
     * @param ink    the only color drawn
     */
    public static void paint(Graphics2D g, Rectangle square, WarningGroup group, Color ink) {
        int size = Math.min(square.width, square.height);
        if (size < 6) {
            return;
        }
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            double x = square.x + (square.width - size) / 2.0;
            double y = square.y + (square.height - size) / 2.0;
            double s = size;
            float line = (float) Math.max(1.2, s / 12.0);
            g2.setColor(ink);
            g2.setStroke(new BasicStroke(line, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            // a margin of one pen width keeps every stroke inside the square
            double m = line + s * 0.04;
            double x0 = x + m;
            double y0 = y + m;
            double w = s - 2 * m;
            switch (group) {
                case THUNDERSTORM -> bolt(g2, x0, y0, w);
                case WIND -> wind(g2, x0, y0, w);
                case TORNADO -> tornado(g2, x0, y0, w);
                case RAIN -> rain(g2, x0, y0, w);
                case HAIL -> hail(g2, x0, y0, w, line);
                case SNOW -> flake(g2, x0 + w / 2, y0 + w / 2, w / 2);
                case FOG -> fog(g2, x0, y0, w);
                case FROST -> frost(g2, x0, y0, w, line);
                case ICE -> ice(g2, x0, y0, w);
                case THAW -> thaw(g2, x0, y0, w);
                case HEAT -> heat(g2, x0, y0, w, line);
                case UV -> sun(g2, x0 + w / 2, y0 + w / 2, w / 2, true);
                case OTHER -> triangle(g2, x0, y0, w, line);
            }
        } finally {
            g2.dispose();
        }
    }

    private static void bolt(Graphics2D g, double x, double y, double w) {
        Path2D p = new Path2D.Double();
        p.moveTo(x + w * 0.58, y);
        p.lineTo(x + w * 0.18, y + w * 0.56);
        p.lineTo(x + w * 0.46, y + w * 0.56);
        p.lineTo(x + w * 0.34, y + w);
        p.lineTo(x + w * 0.82, y + w * 0.40);
        p.lineTo(x + w * 0.54, y + w * 0.40);
        p.lineTo(x + w * 0.70, y);
        p.closePath();
        g.fill(p);
        g.draw(p);
    }

    private static void wind(Graphics2D g, double x, double y, double w) {
        double[] rows = {0.22, 0.50, 0.78};
        double[] lengths = {0.70, 0.95, 0.55};
        for (int i = 0; i < rows.length; i++) {
            double ry = y + w * rows[i];
            double end = x + w * lengths[i];
            double r = w * 0.12;
            Path2D p = new Path2D.Double();
            p.moveTo(x, ry);
            p.lineTo(end - r, ry);
            // a curl at the end of the stream line
            p.append(new Arc2D.Double(end - 2 * r, ry - 2 * r, 2 * r, 2 * r, 270, 200, Arc2D.OPEN), true);
            g.draw(p);
        }
    }

    private static void tornado(Graphics2D g, double x, double y, double w) {
        double[][] rows = {{0.0, 1.0}, {0.12, 0.88}, {0.25, 0.75}, {0.36, 0.62}, {0.44, 0.54}};
        for (int i = 0; i < rows.length; i++) {
            double ry = y + w * (0.08 + i * 0.21);
            g.draw(new Line2D.Double(x + w * rows[i][0], ry, x + w * rows[i][1], ry));
        }
    }

    private static void cloud(Graphics2D g, double x, double y, double w, double h) {
        Path2D p = new Path2D.Double();
        p.append(new Ellipse2D.Double(x, y + h * 0.35, w * 0.45, h * 0.65), false);
        p.append(new Ellipse2D.Double(x + w * 0.25, y, w * 0.5, h * 0.85), false);
        p.append(new Ellipse2D.Double(x + w * 0.55, y + h * 0.3, w * 0.45, h * 0.7), false);
        java.awt.geom.Area area = new java.awt.geom.Area(p);
        area.add(new java.awt.geom.Area(new java.awt.geom.Rectangle2D.Double(x + w * 0.2, y + h * 0.6, w * 0.6, h * 0.4)));
        g.draw(area);
    }

    private static void rain(Graphics2D g, double x, double y, double w) {
        cloud(g, x, y, w, w * 0.5);
        for (int i = 0; i < 3; i++) {
            double dx = x + w * (0.22 + i * 0.28);
            g.draw(new Line2D.Double(dx, y + w * 0.66, dx - w * 0.1, y + w));
        }
    }

    private static void hail(Graphics2D g, double x, double y, double w, float line) {
        cloud(g, x, y, w, w * 0.5);
        double r = Math.max(line, w * 0.08);
        for (int i = 0; i < 3; i++) {
            double cx = x + w * (0.22 + i * 0.28);
            double cy = y + w * (i % 2 == 0 ? 0.76 : 0.9);
            g.fill(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
        }
    }

    private static void flake(Graphics2D g, double cx, double cy, double r) {
        for (int i = 0; i < 3; i++) {
            double a = Math.PI / 3 * i + Math.PI / 2;
            double dx = Math.cos(a) * r;
            double dy = Math.sin(a) * r;
            g.draw(new Line2D.Double(cx - dx, cy - dy, cx + dx, cy + dy));
            for (int sign : new int[] {-1, 1}) {
                double bx = cx + sign * dx * 0.6;
                double by = cy + sign * dy * 0.6;
                for (int side : new int[] {-1, 1}) {
                    double b = a + side * Math.PI / 4;
                    g.draw(new Line2D.Double(bx, by, bx + sign * Math.cos(b) * r * 0.3,
                            by + sign * Math.sin(b) * r * 0.3));
                }
            }
        }
    }

    private static void fog(Graphics2D g, double x, double y, double w) {
        for (int i = 0; i < 4; i++) {
            double ry = y + w * (0.14 + i * 0.24);
            double inset = i % 2 == 0 ? 0 : w * 0.12;
            g.draw(new Line2D.Double(x + inset, ry, x + w - inset, ry));
        }
    }

    private static void thermometer(Graphics2D g, double x, double y, double w, float line, boolean full) {
        double tubeW = w * 0.24;
        double bulb = w * 0.38;
        double tx = x + w * 0.30 - tubeW / 2;
        g.draw(new RoundRectangle2D.Double(tx, y, tubeW, w - bulb * 0.7, tubeW, tubeW));
        double bx = x + w * 0.30 - bulb / 2;
        g.fill(new Ellipse2D.Double(bx, y + w - bulb, bulb, bulb));
        double level = full ? 0.12 : 0.62;
        g.fill(new java.awt.geom.Rectangle2D.Double(tx + tubeW * 0.3, y + w * level, tubeW * 0.4,
                w * (1 - level) - bulb * 0.5));
    }

    private static void frost(Graphics2D g, double x, double y, double w, float line) {
        thermometer(g, x, y, w, line, false);
        flake(g, x + w * 0.76, y + w * 0.26, w * 0.24);
    }

    private static void heat(Graphics2D g, double x, double y, double w, float line) {
        thermometer(g, x, y, w, line, true);
        sun(g, x + w * 0.76, y + w * 0.26, w * 0.24, false);
    }

    private static void ice(Graphics2D g, double x, double y, double w) {
        // a slipping track: two S-curves over a ground line
        for (int i = 0; i < 2; i++) {
            double ox = x + w * (0.18 + i * 0.36);
            Path2D p = new Path2D.Double();
            p.moveTo(ox, y + w * 0.78);
            p.curveTo(ox + w * 0.35, y + w * 0.62, ox - w * 0.12, y + w * 0.32, ox + w * 0.24, y);
            g.draw(p);
        }
        g.draw(new Line2D.Double(x, y + w * 0.95, x + w, y + w * 0.95));
    }

    private static void thaw(Graphics2D g, double x, double y, double w) {
        Path2D p = new Path2D.Double();
        double cx = x + w / 2;
        p.moveTo(cx, y);
        p.curveTo(cx + w * 0.42, y + w * 0.45, cx + w * 0.42, y + w, cx, y + w);
        p.curveTo(cx - w * 0.42, y + w, cx - w * 0.42, y + w * 0.45, cx, y);
        p.closePath();
        g.draw(p);
        g.draw(new Arc2D.Double(cx - w * 0.2, y + w * 0.5, w * 0.3, w * 0.34, 180, 80, Arc2D.OPEN));
    }

    private static void sun(Graphics2D g, double cx, double cy, double r, boolean label) {
        double core = r * 0.5;
        g.draw(new Ellipse2D.Double(cx - core, cy - core, 2 * core, 2 * core));
        for (int i = 0; i < 8; i++) {
            double a = Math.PI / 4 * i;
            g.draw(new Line2D.Double(cx + Math.cos(a) * r * 0.7, cy + Math.sin(a) * r * 0.7, cx + Math.cos(a) * r,
                    cy + Math.sin(a) * r));
        }
        if (label) {
            g.fill(new Ellipse2D.Double(cx - core * 0.45, cy - core * 0.45, core * 0.9, core * 0.9));
        }
    }

    private static void triangle(Graphics2D g, double x, double y, double w, float line) {
        Path2D p = new Path2D.Double();
        p.moveTo(x + w / 2, y);
        p.lineTo(x + w, y + w);
        p.lineTo(x, y + w);
        p.closePath();
        g.draw(p);
        g.draw(new Line2D.Double(x + w / 2, y + w * 0.38, x + w / 2, y + w * 0.70));
        g.fill(new Ellipse2D.Double(x + w / 2 - line, y + w * 0.82 - line, 2 * line, 2 * line));
    }
}
