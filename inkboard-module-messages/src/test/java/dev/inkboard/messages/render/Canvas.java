package dev.inkboard.messages.render;

import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.spi.render.BundledFonts;
import dev.inkboard.spi.render.GrayPalette;
import dev.inkboard.spi.render.TextPainter;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Set;
import java.util.TreeSet;

/** Test canvas: 8-bit gray, white, Inkboard's rendering hints, quantized to 16 levels like the core does. */
final class Canvas {

    final BufferedImage image;
    RichTextRenderer.Result result;

    private Canvas(int width, int height) {
        image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.dispose();
    }

    /** Renders into {@code area} of a larger canvas WITHOUT a clip, so overflow would be visible. */
    static Canvas render(int width, int height, Rectangle area, RichDocument document, RichTextRenderer.Options options) {
        Canvas canvas = new Canvas(width, height);
        Graphics2D g = canvas.image.createGraphics();
        TextPainter.applyHints(g);
        g.setColor(Color.BLACK);
        canvas.result = RichTextRenderer.render(g, area, document, options, BundledFonts.get());
        g.dispose();
        dev.inkboard.core.render.GrayImages.quantize(canvas.image, new GrayPalette(16));
        return canvas;
    }

    boolean ink(int x, int y) {
        return (image.getRaster().getSample(x, y, 0)) < 160;
    }

    int inkCount(Rectangle r) {
        int count = 0;
        for (int y = r.y; y < r.y + r.height; y++) {
            for (int x = r.x; x < r.x + r.width; x++) {
                if (ink(x, y)) {
                    count++;
                }
            }
        }
        return count;
    }

    int inkCount() {
        return inkCount(new Rectangle(0, 0, image.getWidth(), image.getHeight()));
    }

    /** Smallest rectangle with all ink, or null. */
    Rectangle inkBounds() {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRaster().getSample(x, y, 0) < 255) {
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        return maxX < 0 ? null : new Rectangle(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    /** Ink bounds of the dark pixels only (anti-aliasing fringe ignored). */
    Rectangle darkBounds() {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (ink(x, y)) {
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        return maxX < 0 ? null : new Rectangle(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    /** Longest horizontal run of ink pixels in a row. */
    int longestRun(int y) {
        int best = 0;
        int run = 0;
        for (int x = 0; x < image.getWidth(); x++) {
            run = ink(x, y) ? run + 1 : 0;
            best = Math.max(best, run);
        }
        return best;
    }

    Set<Integer> grays() {
        Set<Integer> grays = new TreeSet<>();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                grays.add(image.getRaster().getSample(x, y, 0));
            }
        }
        return grays;
    }

    byte[] pixels() {
        return ((java.awt.image.DataBufferByte) image.getRaster().getDataBuffer()).getData().clone();
    }
}
