package dev.inkboard.spi.render;

import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.util.Map;
import java.util.Optional;

/**
 * Symbols the bundled font (Atkinson Hyperlegible, 369 glyphs, Latin only) does not have but that
 * are typical for personal messages. They are drawn as small Java2D vector shapes in the size of
 * the surrounding text, so they look crisp in 16 grays. Each maps the code points that mean it,
 * with or without the emoji/text variation selector (♥ and ♥\ufe0f and ❤\ufe0f are all the heart).
 *
 * <p>Everything else the font cannot draw becomes the {@linkplain #PLACEHOLDER placeholder}, never
 * a "tofu" box.
 */
public enum Symbol {
    HEART(true, 0x2665, 0x2764, 0x2763, 0x1F496, 0x1F497, 0x1F493, 0x1F495, 0x1F49E),
    HEART_OUTLINE(false, 0x2661),
    STAR(true, 0x2605, 0x2B50, 0x1F31F),
    STAR_OUTLINE(false, 0x2606),
    SUN(true, 0x2600, 0x263C, 0x1F31E),
    SMILEY(false, 0x263A, 0x1F642, 0x1F60A, 0x1F600, 0x1F603, 0x1F604),
    CHECK(false, 0x2713, 0x2714, 0x2705),
    DOT(true, 0x25CF, 0x26AB),
    ARROW_RIGHT(false, 0x2192, 0x27A1),
    ARROW_LEFT(false, 0x2190, 0x2B05),
    ARROW_UP(false, 0x2191, 0x2B06),
    ARROW_DOWN(false, 0x2193, 0x2B07),
    SNOWFLAKE(false, 0x2744, 0x2745, 0x2746),
    /** Anything the font cannot show: a circle with a question mark. */
    PLACEHOLDER(false);

    private static final Map<Integer, Symbol> BY_CODE_POINT;

    static {
        java.util.HashMap<Integer, Symbol> map = new java.util.HashMap<>();
        for (Symbol symbol : values()) {
            for (int cp : symbol.codePoints) {
                map.put(cp, symbol);
            }
        }
        BY_CODE_POINT = Map.copyOf(map);
    }

    private final boolean filled;
    private final int[] codePoints;

    Symbol(boolean filled, int... codePoints) {
        this.filled = filled;
        this.codePoints = codePoints;
    }

    /** The symbol that stands for this code point, if there is one. */
    public static Optional<Symbol> of(int codePoint) {
        return Optional.ofNullable(BY_CODE_POINT.get(codePoint));
    }

    /** All code points with a vector fallback (for the documentation and the editor hint). */
    public static java.util.List<Integer> supportedCodePoints() {
        return BY_CODE_POINT.keySet().stream().sorted().toList();
    }

    private static final java.util.Map<String, int[]> INK = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Where {@link #paint} puts ink, measured once per symbol, size and weight by drawing it
     * (antialiased) into a scratch image: {@code {minX, minY, maxX, maxY}} relative to {@code x} and
     * the baseline, max exclusive. The layout reserves this space so symbols never leave the area.
     */
    public int[] inkBounds(int fontSize, boolean bold) {
        return INK.computeIfAbsent(name() + ':' + fontSize + ':' + bold, key -> {
            int pad = Math.max(8, fontSize * 2);
            int side = fontSize + 2 * pad;
            java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(side, side,
                    java.awt.image.BufferedImage.TYPE_BYTE_GRAY);
            Graphics2D g = image.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, side, side);
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(java.awt.RenderingHints.KEY_STROKE_CONTROL, java.awt.RenderingHints.VALUE_STROKE_PURE);
            g.setColor(java.awt.Color.BLACK);
            int x = pad;
            int baseline = pad + fontSize;
            paint(g, x, baseline, fontSize, bold);
            g.dispose();
            int minX = side, minY = side, maxX = -1, maxY = -1;
            java.awt.image.Raster raster = image.getRaster();
            for (int y = 0; y < side; y++) {
                for (int px = 0; px < side; px++) {
                    if (raster.getSample(px, y, 0) < 255) {
                        minX = Math.min(minX, px);
                        maxX = Math.max(maxX, px);
                        minY = Math.min(minY, y);
                        maxY = Math.max(maxY, y);
                    }
                }
            }
            if (maxX < 0) {
                return new int[] {0, 0, 0, 0};
            }
            // one pixel of margin: the real render may sit on another sub-pixel phase
            return new int[] {minX - x - 1, minY - baseline - 1, maxX + 2 - x, maxY + 2 - baseline};
        });
    }

    /** Advance width of the symbol for a font size. */
    public int advance(float fontSize) {
        return Math.max(1, Math.round(fontSize * (this == DOT ? 0.6f : 0.95f)));
    }

    /**
     * Draws the symbol with the current color.
     *
     * @param x        left edge of its advance box
     * @param baseline baseline of the line
     * @param fontSize font size in pixels of the surrounding text
     * @param bold     heavier strokes
     */
    public void paint(Graphics2D g, int x, int baseline, float fontSize, boolean bold) {
        float advance = advance(fontSize);
        // the shape sits in a square of cap height, centred in the advance, on the baseline
        float size = fontSize * (this == DOT ? 0.38f : 0.72f);
        float left = x + (advance - size) / 2f;
        float top = baseline - size - (this == DOT ? fontSize * 0.17f : 0f);
        float stroke = Math.max(1f, fontSize * (bold ? 0.11f : 0.075f));
        BasicStroke pen = new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
        g.setStroke(pen);
        switch (this) {
            case HEART, HEART_OUTLINE -> draw(g, heart(left, top, size), filled);
            case STAR, STAR_OUTLINE -> draw(g, star(left, top, size), filled);
            case DOT -> g.fill(new Ellipse2D.Float(left, top, size, size));
            case SUN -> {
                float core = size * 0.5f;
                float cx = left + size / 2f;
                float cy = top + size / 2f;
                g.fill(new Ellipse2D.Float(cx - core / 2f, cy - core / 2f, core, core));
                g.setStroke(new BasicStroke(Math.max(1f, stroke * 0.8f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                for (int i = 0; i < 8; i++) {
                    double angle = Math.PI * i / 4;
                    double inner = core * 0.75;
                    double outer = size * 0.52;
                    g.draw(new Line2D.Double(cx + Math.cos(angle) * inner, cy + Math.sin(angle) * inner,
                            cx + Math.cos(angle) * outer, cy + Math.sin(angle) * outer));
                }
            }
            case SMILEY -> {
                g.draw(new Ellipse2D.Float(left, top, size, size));
                float eye = Math.max(1.5f, size * 0.12f);
                g.fill(new Ellipse2D.Float(left + size * 0.32f - eye / 2, top + size * 0.36f - eye / 2, eye, eye));
                g.fill(new Ellipse2D.Float(left + size * 0.68f - eye / 2, top + size * 0.36f - eye / 2, eye, eye));
                g.draw(new Arc2D.Float(left + size * 0.25f, top + size * 0.3f, size * 0.5f, size * 0.45f, 200, 140,
                        Arc2D.OPEN));
            }
            case CHECK -> {
                Path2D.Float path = new Path2D.Float();
                path.moveTo(left + size * 0.08f, top + size * 0.55f);
                path.lineTo(left + size * 0.38f, top + size * 0.88f);
                path.lineTo(left + size * 0.95f, top + size * 0.12f);
                g.setStroke(new BasicStroke(stroke * 1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(path);
            }
            case ARROW_RIGHT, ARROW_LEFT, ARROW_UP, ARROW_DOWN -> drawArrow(g, left, top, size);
            case SNOWFLAKE -> {
                float cx = left + size / 2f;
                float cy = top + size / 2f;
                for (int i = 0; i < 6; i++) {
                    double angle = Math.PI / 2 + Math.PI * i / 3;
                    double tipX = cx + Math.cos(angle) * size / 2;
                    double tipY = cy + Math.sin(angle) * size / 2;
                    g.draw(new Line2D.Double(cx, cy, tipX, tipY));
                    // a small V on each arm
                    double branchX = cx + Math.cos(angle) * size * 0.3;
                    double branchY = cy + Math.sin(angle) * size * 0.3;
                    for (int side : new int[] {-1, 1}) {
                        double a = angle + side * Math.PI / 4;
                        g.draw(new Line2D.Double(branchX, branchY, branchX + Math.cos(a) * size * 0.16,
                                branchY + Math.sin(a) * size * 0.16));
                    }
                }
            }
            case PLACEHOLDER -> {
                float ring = Math.max(1f, fontSize * 0.06f);
                g.setStroke(new BasicStroke(ring));
                g.draw(new Ellipse2D.Float(left, top, size, size));
                // a question mark drawn as strokes: hook and dot
                Path2D.Float hook = new Path2D.Float();
                hook.moveTo(left + size * 0.34f, top + size * 0.36f);
                hook.curveTo(left + size * 0.34f, top + size * 0.12f, left + size * 0.68f, top + size * 0.14f,
                        left + size * 0.66f, top + size * 0.36f);
                hook.curveTo(left + size * 0.64f, top + size * 0.50f, left + size * 0.50f, top + size * 0.48f,
                        left + size * 0.50f, top + size * 0.64f);
                g.setStroke(new BasicStroke(ring * 1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.draw(hook);
                float dot = Math.max(1.5f, ring * 1.4f);
                g.fill(new Ellipse2D.Float(left + size * 0.5f - dot / 2, top + size * 0.80f - dot / 2, dot, dot));
            }
            default -> throw new IllegalStateException("Unknown symbol " + this);
        }
    }

    private static void draw(Graphics2D g, Shape shape, boolean fill) {
        if (fill) {
            g.fill(shape);
        }
        g.draw(shape);
    }

    private static Shape heart(float left, float top, float size) {
        Path2D.Float path = new Path2D.Float();
        float cx = left + size / 2f;
        path.moveTo(cx, top + size);
        path.curveTo(left - size * 0.05f, top + size * 0.55f, left, top + size * 0.05f, cx - size * 0.24f, top + size * 0.04f);
        path.curveTo(cx - size * 0.1f, top + size * 0.03f, cx, top + size * 0.15f, cx, top + size * 0.25f);
        path.curveTo(cx, top + size * 0.15f, cx + size * 0.1f, top + size * 0.03f, cx + size * 0.24f, top + size * 0.04f);
        path.curveTo(left + size, top + size * 0.05f, left + size * 1.05f, top + size * 0.55f, cx, top + size);
        path.closePath();
        return path;
    }

    private static Shape star(float left, float top, float size) {
        Path2D.Float path = new Path2D.Float();
        double cx = left + size / 2.0;
        double cy = top + size * 0.54;
        double outer = size * 0.54;
        double inner = outer * 0.42;
        for (int i = 0; i < 10; i++) {
            double r = i % 2 == 0 ? outer : inner;
            double angle = -Math.PI / 2 + Math.PI * i / 5;
            double px = cx + Math.cos(angle) * r;
            double py = cy + Math.sin(angle) * r;
            if (i == 0) {
                path.moveTo(px, py);
            } else {
                path.lineTo(px, py);
            }
        }
        path.closePath();
        return path;
    }

    private void drawArrow(Graphics2D g, float left, float top, float size) {
        float cx = left + size / 2f;
        float cy = top + size / 2f;
        float head = size * 0.32f;
        float[] tip;
        float[] tail;
        switch (this) {
            case ARROW_RIGHT -> {
                tip = new float[] {left + size, cy};
                tail = new float[] {left, cy};
            }
            case ARROW_LEFT -> {
                tip = new float[] {left, cy};
                tail = new float[] {left + size, cy};
            }
            case ARROW_UP -> {
                tip = new float[] {cx, top};
                tail = new float[] {cx, top + size};
            }
            default -> {
                tip = new float[] {cx, top + size};
                tail = new float[] {cx, top};
            }
        }
        g.draw(new Line2D.Float(tail[0], tail[1], tip[0], tip[1]));
        double angle = Math.atan2(tip[1] - tail[1], tip[0] - tail[0]);
        for (int side : new int[] {-1, 1}) {
            double a = angle + Math.PI + side * Math.PI / 4;
            g.draw(new Line2D.Double(tip[0], tip[1], tip[0] + Math.cos(a) * head, tip[1] + Math.sin(a) * head));
        }
    }
}
