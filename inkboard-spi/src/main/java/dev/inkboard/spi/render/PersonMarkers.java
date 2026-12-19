package dev.inkboard.spi.render;

import dev.inkboard.spi.person.Person;
import dev.inkboard.spi.person.PersonMarker;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;

/**
 * Draws person markers: a badge (circle, square or diamond) with the person's short label, in the
 * person's gray tone and style ({@link PersonMarker}). Every widget that shows person-owned items uses this one painter, so a
 * person looks the same everywhere (and on the status page of the web UI, which mimics it).
 *
 * <ul>
 *   <li>{@code SOLID}: filled with the tone, black frame, label in black or white (whichever contrasts);</li>
 *   <li>{@code OUTLINE}: thick ring in the tone, white inside, black label;</li>
 *   <li>{@code STRIPED}: ring of diagonal stripes in the tone, white inside, black label;</li>
 *   <li>{@code DOTTED}: ring of dots in the tone, white inside, black label;</li>
 *   <li>{@code SQUARE} / {@code DIAMOND}: like solid, as a square or a diamond;</li>
 *   <li>{@code SQUARE_RING}: like outline, as a square;</li>
 *   <li>{@code HALF}: circle with the left half in the tone, black label with a white halo.</li>
 * </ul>
 * Shared (household) items get {@link #paintShared}, a small house, or nothing.
 *
 * <p>Restores the graphics state it changes (paint, stroke, font, clip).
 */
public final class PersonMarkers {

    /** Badge diameter on the reference device for normal list text. */
    public static final int DEFAULT_SIZE = 34;

    private PersonMarkers() {
    }

    /** The badge diameter for a target, scaled from {@link #DEFAULT_SIZE}. */
    public static int size(RenderContext ctx) {
        return ctx.px(DEFAULT_SIZE);
    }

    /**
     * Draws the badge of a person.
     *
     * @param x    left edge of the badge
     * @param y    top edge of the badge
     * @param size diameter in pixels (at least 8 is useful)
     */
    public static void paint(Graphics2D g, Person person, int x, int y, int size, RenderContext ctx) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.clipRect(x - 1, y - 1, size + 2, size + 2);
            draw(g2, person.marker(), person.shortLabel(), x, y, size, ctx);
        } finally {
            g2.dispose();
        }
    }

    private static void draw(Graphics2D g, PersonMarker marker, String label, int x, int y, int size,
            RenderContext ctx) {
        GrayPalette palette = ctx.palette();
        Color tone = palette.shade(marker.brightness());
        float frame = Math.max(1f, size / 16f);
        double ring = Math.max(2.0, size * 0.2);
        Shape outer;
        Shape inner;
        switch (marker.style()) {
            case SQUARE, SQUARE_RING -> {
                outer = new Rectangle2D.Double(x + frame / 2, y + frame / 2, size - frame, size - frame);
                inner = new Rectangle2D.Double(x + ring, y + ring, size - 2 * ring, size - 2 * ring);
            }
            case DIAMOND -> {
                outer = diamond(x + frame / 2, y + frame / 2, size - frame);
                inner = outer;
            }
            default -> {
                outer = new Ellipse2D.Double(x + frame / 2, y + frame / 2, size - frame, size - frame);
                inner = new Ellipse2D.Double(x + ring, y + ring, size - 2 * ring, size - 2 * ring);
            }
        }
        Color text = palette.black();
        boolean halo = false;
        double labelArea;
        switch (marker.style()) {
            case SOLID, SQUARE, DIAMOND -> {
                g.setColor(tone);
                g.fill(outer);
                text = marker.tone() <= 7 ? palette.white() : palette.black();
                labelArea = size * switch (marker.style()) {
                    case SQUARE -> 0.8;
                    case DIAMOND -> 0.52;
                    default -> 0.74;
                };
            }
            case OUTLINE, SQUARE_RING -> {
                g.setColor(tone);
                g.fill(outer);
                g.setColor(palette.white());
                g.fill(inner);
                labelArea = inner.getBounds2D().getWidth() * 0.92;
            }
            case HALF -> {
                g.setColor(palette.white());
                g.fill(outer);
                Shape clip = g.getClip();
                g.clip(new Rectangle2D.Double(x, y, size / 2.0, size));
                g.setColor(tone);
                g.fill(outer);
                g.setClip(clip);
                halo = true;
                labelArea = size * 0.74;
            }
            case STRIPED -> {
                g.setColor(palette.white());
                g.fill(outer);
                Shape clip = g.getClip();
                g.clip(outer);
                g.setColor(tone);
                g.setStroke(new BasicStroke((float) Math.max(1.5, size / 11.0)));
                double step = Math.max(3.0, size / 5.0);
                for (double d = -size; d < 2 * size; d += step) {
                    g.draw(new Line2D.Double(x + d, y + size, x + d + size, y));
                }
                g.setClip(clip);
                g.setColor(palette.white());
                g.fill(inner);
                labelArea = inner.getBounds2D().getWidth() * 0.92;
            }
            case DOTTED -> {
                g.setColor(palette.white());
                g.fill(outer);
                g.setColor(tone);
                int dots = Math.max(8, (int) Math.round(Math.PI * size / Math.max(4.0, ring * 1.6)));
                double radius = Math.max(1.0, ring * 0.34);
                double center = size / 2.0;
                double orbit = center - ring / 2.0 - frame / 2;
                for (int i = 0; i < dots; i++) {
                    double angle = 2 * Math.PI * i / dots;
                    double cx = x + center + orbit * Math.cos(angle);
                    double cy = y + center + orbit * Math.sin(angle);
                    g.fill(new Ellipse2D.Double(cx - radius, cy - radius, 2 * radius, 2 * radius));
                }
                labelArea = inner.getBounds2D().getWidth() * 0.92;
            }
            default -> throw new IllegalStateException("Unknown marker style " + marker.style());
        }
        g.setColor(palette.black());
        g.setStroke(new BasicStroke(frame));
        g.draw(outer);

        if (label == null || label.isBlank() || labelArea < 4) {
            return;
        }
        // as every other user text: no missing-glyph boxes; ♥ ★ ☀ ... become vector symbols, other symbols and
        // emoji the font lacks are dropped (a label of nothing but those shows "?")
        Font base = ctx.fonts().bold(1f);
        label = TextPainter.displayable(label, base);
        Font font = TextPainter.fit(g, base, label, (int) Math.floor(labelArea),
                (float) Math.max(6, size * 0.46), 6f);
        g.setFont(font);
        FontMetrics metrics = g.getFontMetrics();
        int width = TextPainter.width(metrics, label);
        int baseline = y + (size - metrics.getAscent() - metrics.getDescent()) / 2 + metrics.getAscent();
        int left = x + (size - width) / 2;
        boolean symbols = font.canDisplayUpTo(label) != -1;
        if (halo && symbols) {
            // vector symbols have no glyph outline: the white halo is the label drawn white around the position
            int d = Math.max(1, Math.round(size / 24f));
            g.setColor(palette.white());
            for (int dx = -d; dx <= d; dx += d) {
                for (int dy = -d; dy <= d; dy += d) {
                    if (dx != 0 || dy != 0) {
                        TextPainter.drawString(g, label, left + dx, baseline + dy);
                    }
                }
            }
            g.setColor(text);
            TextPainter.drawString(g, label, left, baseline);
            return;
        }
        if (halo) {
            // readable on the dark and the white half: a white outline around black glyphs
            Shape glyphs = font.createGlyphVector(g.getFontRenderContext(), label).getOutline(left, baseline);
            g.setColor(palette.white());
            g.setStroke(new BasicStroke(Math.max(1.5f, size / 12f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(glyphs);
            g.setColor(text);
            g.fill(glyphs);
            return;
        }
        g.setColor(text);
        TextPainter.drawString(g, label, left, baseline);
    }

    private static Shape diamond(double x, double y, double size) {
        Path2D path = new Path2D.Double();
        path.moveTo(x + size / 2, y);
        path.lineTo(x + size, y + size / 2);
        path.lineTo(x + size / 2, y + size);
        path.lineTo(x, y + size / 2);
        path.closePath();
        return path;
    }

    /**
     * Draws the household symbol (a small house outline) for shared items, in dark gray, inside a
     * {@code size} square.
     */
    public static void paintShared(Graphics2D g, int x, int y, int size, RenderContext ctx) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            float line = Math.max(1.5f, size / 12f);
            double pad = size * 0.16;
            double left = x + pad;
            double right = x + size - pad;
            double top = y + pad;
            double bottom = y + size - pad;
            double eave = top + (bottom - top) * 0.45;
            Path2D house = new Path2D.Double();
            house.moveTo(left, eave);
            house.lineTo((left + right) / 2, top);
            house.lineTo(right, eave);
            house.lineTo(right - (right - left) * 0.12, eave);
            house.lineTo(right - (right - left) * 0.12, bottom);
            house.lineTo(left + (right - left) * 0.12, bottom);
            house.lineTo(left + (right - left) * 0.12, eave);
            house.closePath();
            g2.setColor(ctx.palette().dark());
            g2.setStroke(new BasicStroke(line, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(house);
        } finally {
            g2.dispose();
        }
    }
}
