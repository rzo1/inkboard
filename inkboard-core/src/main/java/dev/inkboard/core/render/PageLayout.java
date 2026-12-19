package dev.inkboard.core.render;

import java.awt.Rectangle;

/**
 * How a page canvas is divided (binding rule G1 of the orchestrator, shared with the layout
 * editor): with the footer on, a full-width footer band of {@link #footerHeight(int)} pixels at the
 * bottom (corner bottom-left/bottom-right) or the top (top-left/top-right); the widgets sit in the
 * content rectangle, the rest of the canvas. With the footer off the content rectangle is the whole
 * canvas. The rows of the grid follow from the content rectangle (G2). The editor JSON
 * ({@code TargetJson}), the validation of saved widgets and the renderer all use this one class.
 *
 * @param canvasWidth  width of the logical canvas (device resolution after the configured rotation)
 * @param canvasHeight height of the logical canvas
 * @param footer       the footer band, or {@code null} if the footer is off
 * @param gridArea     the content rectangle; widgets never leave it
 * @param grid         the grid inside {@code gridArea} (coordinates relative to its top left corner)
 */
public record PageLayout(int canvasWidth, int canvasHeight, Rectangle footer, Rectangle gridArea, GridGeometry grid) {

    /** G1: the band is {@code round(logicalHeight * 0.025)} pixels high, at least this. */
    static final int FOOTER_MIN_HEIGHT = 24;

    public static PageLayout of(int canvasWidth, int canvasHeight, FooterSettings settings) {
        if (canvasWidth < 1 || canvasHeight < 1) {
            throw new IllegalArgumentException("Invalid canvas size " + canvasWidth + "x" + canvasHeight);
        }
        int height = settings.enabled() ? footerHeight(canvasHeight) : 0;
        if (height == 0 || height >= canvasHeight) {
            // footer off, or a canvas too small for a band (targets are at least 100 px, so only in tests)
            Rectangle all = new Rectangle(0, 0, canvasWidth, canvasHeight);
            return new PageLayout(canvasWidth, canvasHeight, null, all, new GridGeometry(canvasWidth, canvasHeight));
        }
        boolean top = settings.corner().top();
        Rectangle footer = new Rectangle(0, top ? 0 : canvasHeight - height, canvasWidth, height);
        Rectangle content = new Rectangle(0, top ? height : 0, canvasWidth, canvasHeight - height);
        return new PageLayout(canvasWidth, canvasHeight, footer, content,
                new GridGeometry(content.width, content.height));
    }

    /** The layout of a device: with rotation 90 or 270 the canvas is {@code deviceHeight x deviceWidth}. */
    public static PageLayout ofDevice(int deviceWidth, int deviceHeight, int rotation, FooterSettings settings) {
        boolean turned = rotation == 90 || rotation == 270;
        return of(turned ? deviceHeight : deviceWidth, turned ? deviceWidth : deviceHeight, settings);
    }

    /** G1: {@code max(24, round(logicalHeight * 0.025))}, 36 for 1448 and 27 for 1072. */
    static int footerHeight(int canvasHeight) {
        return (int) Math.max(FOOTER_MIN_HEIGHT, Math.round(canvasHeight * 0.025));
    }

    /** The content rectangle (alias of {@link #gridArea()}, the name of the frontend contract). */
    public Rectangle content() {
        return gridArea;
    }

    /** The pixel area of a block of grid cells on the canvas. */
    public Rectangle cell(int x, int y, int w, int h) {
        Rectangle bounds = grid.bounds(x, y, w, h);
        bounds.translate(gridArea.x, gridArea.y);
        return bounds;
    }
}
