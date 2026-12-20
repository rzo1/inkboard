package dev.inkboard.photo.demo;

import dev.inkboard.photo.image.ImageCodec;
import dev.inkboard.photo.store.Photo;
import dev.inkboard.photo.store.PhotoLibrary;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Demo photos for the screenshot gallery and tests: color pictures drawn here plus one public-domain photo of a cat
 * (no personal data), stored as masters exactly like uploads (sRGB JPEG), served by an in-memory
 * {@link PhotoLibrary}.
 *
 * <p>The cat photo ({@code tabby-cat.jpg}, downscaled to 999 x 1200) is "Tabby cat with blue eyes" by AdinaVoicu
 * (Pixabay), from Wikimedia Commons, CC0; see {@code THIRD_PARTY.md}.
 */
public final class PhotoDemoData {

    public static final String SUNSET = "20000000-0000-4000-8000-000000000001";
    public static final String VINEYARD = "20000000-0000-4000-8000-000000000002";
    public static final String OUTING = "20000000-0000-4000-8000-000000000003";
    public static final String CAT = "20000000-0000-4000-8000-000000000004";

    private static final String CAT_RESOURCE = "tabby-cat.jpg";

    private PhotoDemoData() {
    }

    /** The demo photos: a sunset at the river, vineyard hills, a family outing (persons 1 and 2), a cat. */
    public static List<Photo> photos() {
        return List.of(
                photo(SUNSET, "Sonnenuntergang am Neckar", LocalDate.of(2026, 8, 15), "Sommer", List.of("neckar"),
                        List.of(), 1600, 1200, 0.5, 0.5, 1),
                photo(VINEYARD, "Weinberge im Herbst", LocalDate.of(2026, 10, 3), "Herbst", List.of("wandern"),
                        List.of(), 1600, 1067, 0.6, 0.5, 2),
                photo(OUTING, "Ausflug zur Burg", LocalDate.of(2026, 9, 20), "Herbst", List.of("familie"),
                        List.of(1L, 2L), 1600, 1200, 0.5, 0.6, 3),
                photo(CAT, "Katze mit blauen Augen", LocalDate.of(2026, 7, 12), "Tiere", List.of("katze"),
                        List.of(), 999, 1200, 0.48, 0.45, 4));
    }

    private static Photo photo(String id, String caption, LocalDate taken, String album, List<String> tags,
            List<Long> persons, int w, int h, double fx, double fy, int order) {
        Instant created = Instant.parse("2026-11-01T10:00:00Z").plusSeconds(order * 60L);
        return new Photo(id, caption, taken, album, tags, persons, true, fx, fy, w, h, 1, 0, created, created);
    }

    /** The master of a demo photo, drawn and JPEG-encoded like an upload. */
    public static byte[] master(String id) {
        if (CAT.equals(id)) {
            return catJpeg();
        }
        BufferedImage image = switch (id) {
            case SUNSET -> sunset(1600, 1200);
            case VINEYARD -> vineyard(1600, 1067);
            case OUTING -> outing(1600, 1200);
            default -> throw new IllegalArgumentException("No demo photo " + id);
        };
        int w = image.getWidth();
        int h = image.getHeight();
        return ImageCodec.writeJpeg(w, h, image.getRGB(0, 0, w, h, null, 0, w), 0.9f);
    }

    /** An in-memory library of the demo photos (masters drawn once). */
    public static PhotoLibrary library() {
        return library(photos());
    }

    /** An in-memory library of the given photos (demo masters by id). */
    public static PhotoLibrary library(List<Photo> photos) {
        Map<String, byte[]> masters = Map.of(SUNSET, master(SUNSET), VINEYARD, master(VINEYARD), OUTING,
                master(OUTING), CAT, master(CAT));
        return new PhotoLibrary() {
            @Override
            public List<Photo> enabledPhotos() {
                return photos.stream().filter(Photo::enabled).toList();
            }

            @Override
            public int count() {
                return photos.size();
            }

            @Override
            public Optional<Photo> photo(String id) {
                return photos.stream().filter(p -> p.id().equals(id)).findFirst();
            }

            @Override
            public Optional<byte[]> master(String id) {
                return Optional.ofNullable(masters.get(id));
            }
        };
    }

    /** The cat photo as stored in the module (already an sRGB baseline JPEG without metadata). */
    private static byte[] catJpeg() {
        try (InputStream in = PhotoDemoData.class.getResourceAsStream(CAT_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing demo photo resource " + CAT_RESOURCE);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Graphics2D graphics(BufferedImage image) {
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        return g;
    }

    static BufferedImage sunset(int w, int h) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = graphics(image);
        g.setPaint(new GradientPaint(0, 0, new Color(38, 52, 120), 0, h * 0.6f, new Color(250, 160, 80)));
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(255, 220, 120));
        g.fill(new Ellipse2D.Double(w * 0.58, h * 0.36, h * 0.2, h * 0.2));
        // hills
        Path2D hills = new Path2D.Double();
        hills.moveTo(0, h * 0.6);
        for (int x = 0; x <= w; x += 20) {
            hills.lineTo(x, h * 0.55 + Math.sin(x / (double) w * 7) * h * 0.04 + Math.sin(x / 90.0) * 6);
        }
        hills.lineTo(w, h);
        hills.lineTo(0, h);
        hills.closePath();
        g.setColor(new Color(60, 70, 50));
        g.fill(hills);
        // river with reflections
        g.setPaint(new GradientPaint(0, h * 0.7f, new Color(90, 80, 110), 0, h, new Color(30, 40, 70)));
        g.fillRect(0, (int) (h * 0.7), w, h);
        g.setColor(new Color(255, 200, 110));
        for (int i = 0; i < 14; i++) {
            int y = (int) (h * 0.72 + i * h * 0.018);
            int len = (int) (h * 0.16 * (1 - i / 16.0));
            g.fillRect((int) (w * 0.58 + h * 0.1) - len / 2, y, len, Math.max(2, h / 300));
        }
        // a tree silhouette left
        g.setColor(new Color(20, 25, 20));
        g.fillRect((int) (w * 0.12), (int) (h * 0.35), w / 60, (int) (h * 0.3));
        g.fill(new Ellipse2D.Double(w * 0.05, h * 0.2, w * 0.17, h * 0.22));
        g.dispose();
        return image;
    }

    static BufferedImage vineyard(int w, int h) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = graphics(image);
        g.setPaint(new GradientPaint(0, 0, new Color(120, 170, 230), 0, h * 0.4f, new Color(220, 235, 250)));
        g.fillRect(0, 0, w, h);
        g.setColor(Color.WHITE);
        g.fill(new Ellipse2D.Double(w * 0.15, h * 0.08, w * 0.18, h * 0.08));
        g.fill(new Ellipse2D.Double(w * 0.22, h * 0.05, w * 0.14, h * 0.09));
        Path2D hill = new Path2D.Double();
        hill.moveTo(0, h * 0.45);
        hill.curveTo(w * 0.3, h * 0.25, w * 0.6, h * 0.5, w, h * 0.35);
        hill.lineTo(w, h);
        hill.lineTo(0, h);
        hill.closePath();
        g.setPaint(new GradientPaint(0, h * 0.3f, new Color(200, 150, 50), 0, h, new Color(120, 80, 30)));
        g.fill(hill);
        g.setClip(hill);
        g.setStroke(new BasicStroke(Math.max(3f, w / 200f)));
        g.setColor(new Color(90, 60, 25));
        for (int i = -10; i < 30; i++) {
            g.drawLine((int) (i * w / 18.0), h, (int) (w * 0.5 + i * w / 60.0), (int) (h * 0.3));
        }
        g.setClip(null);
        // a small church tower on the hill
        g.setColor(new Color(235, 225, 210));
        g.fillRect((int) (w * 0.7), (int) (h * 0.22), w / 30, (int) (h * 0.14));
        g.setColor(new Color(150, 40, 30));
        g.fill(new java.awt.Polygon(new int[] {(int) (w * 0.7), (int) (w * 0.7 + w / 60.0), (int) (w * 0.7 + w / 30.0)},
                new int[] {(int) (h * 0.22), (int) (h * 0.15), (int) (h * 0.22)}, 3));
        g.dispose();
        return image;
    }

    static BufferedImage outing(int w, int h) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = graphics(image);
        g.setPaint(new GradientPaint(0, 0, new Color(150, 200, 240), 0, h * 0.5f, new Color(235, 240, 245)));
        g.fillRect(0, 0, w, h);
        // castle on a hill
        g.setColor(new Color(110, 140, 80));
        g.fill(new Ellipse2D.Double(-w * 0.2, h * 0.38, w * 1.4, h * 0.5));
        g.setColor(new Color(170, 160, 150));
        g.fillRect((int) (w * 0.55), (int) (h * 0.24), (int) (w * 0.2), (int) (h * 0.18));
        g.fillRect((int) (w * 0.52), (int) (h * 0.14), (int) (w * 0.07), (int) (h * 0.28));
        g.setColor(new Color(90, 80, 75));
        for (int i = 0; i < 3; i++) {
            g.fillRect((int) (w * 0.523 + i * w * 0.025), (int) (h * 0.125), (int) (w * 0.012), (int) (h * 0.02));
        }
        g.fillRect((int) (w * 0.6), (int) (h * 0.3), (int) (w * 0.02), (int) (h * 0.04));
        g.fillRect((int) (w * 0.68), (int) (h * 0.3), (int) (w * 0.02), (int) (h * 0.04));
        // meadow in front, two "people" as simple shapes
        g.setColor(new Color(70, 120, 50));
        g.fillRect(0, (int) (h * 0.62), w, h);
        drawFigure(g, w * 0.3, h * 0.5, h * 0.36, new Color(200, 50, 60));
        drawFigure(g, w * 0.42, h * 0.56, h * 0.3, new Color(40, 80, 170));
        g.dispose();
        return image;
    }

    private static void drawFigure(Graphics2D g, double x, double y, double size, Color shirt) {
        g.setColor(new Color(240, 200, 170));
        g.fill(new Ellipse2D.Double(x - size * 0.12, y, size * 0.24, size * 0.24));
        g.setColor(shirt);
        g.fill(new java.awt.geom.RoundRectangle2D.Double(x - size * 0.18, y + size * 0.26, size * 0.36, size * 0.45,
                size * 0.1, size * 0.1));
        g.setColor(new Color(40, 40, 50));
        g.fill(new java.awt.geom.Rectangle2D.Double(x - size * 0.15, y + size * 0.7, size * 0.12, size * 0.3));
        g.fill(new java.awt.geom.Rectangle2D.Double(x + size * 0.03, y + size * 0.7, size * 0.12, size * 0.3));
    }
}
