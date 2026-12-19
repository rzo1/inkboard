package dev.inkboard.core.render;

import dev.inkboard.spi.GridSize;
import java.awt.Rectangle;

/**
 * The page grid: {@value GridSize#COLUMNS} columns and {@code rows} rows over the content
 * rectangle (binding rules G2/G3 of the orchestrator, shared with the layout editor):
 * <ul>
 *   <li>{@code rows = max(1, round(12 * content.height / content.width))}, halves rounded up
 *       ({@link Math#round(double)} on a positive double, like JavaScript's {@code Math.round});</li>
 *   <li>column boundary {@code i} (0..12) at {@code floorDiv(i * width, 12)}, row boundary
 *       {@code j} (0..rows) at {@code floorDiv(j * height, rows)}, integer arithmetic only, relative
 *       to the content rectangle; a widget spans from boundary {@code x} to {@code x + w} and from
 *       {@code y} to {@code y + h} (right/bottom exclusive).</li>
 * </ul>
 *
 * @param width  width of the content rectangle in pixels
 * @param height height of the content rectangle in pixels
 * @param rows   number of rows, see {@link #rowsFor(int, int)}
 */
public record GridGeometry(int width, int height, int rows) {

    public GridGeometry {
        if (width < 1 || height < 1) {
            throw new IllegalArgumentException("Invalid content size " + width + "x" + height);
        }
        if (rows < 1) {
            throw new IllegalArgumentException("Invalid number of rows " + rows);
        }
    }

    /** The grid over a content rectangle of this size, with {@link #rowsFor(int, int)} rows. */
    public GridGeometry(int width, int height) {
        this(width, height, rowsFor(width, height));
    }

    /** G2: {@code max(1, round(12 * contentHeight / contentWidth))}, rounded half up. */
    public static int rowsFor(int contentWidth, int contentHeight) {
        return (int) Math.max(1, Math.round(GridSize.COLUMNS * (double) contentHeight / contentWidth));
    }

    public int columns() {
        return GridSize.COLUMNS;
    }

    /** G3: column boundary {@code i} (0..12), relative to the content rectangle. */
    public int columnBoundary(int i) {
        return (int) Math.floorDiv((long) i * width, GridSize.COLUMNS);
    }

    /** G3: row boundary {@code j} (0..rows), relative to the content rectangle. */
    public int rowBoundary(int j) {
        return (int) Math.floorDiv((long) j * height, rows);
    }

    /**
     * The pixel area of a block of cells, relative to the content rectangle. Neighbouring widgets
     * share their edge exactly, and the last column/row ends at the content border.
     */
    public Rectangle bounds(int x, int y, int w, int h) {
        int left = columnBoundary(x);
        int top = rowBoundary(y);
        return new Rectangle(left, top, columnBoundary(x + w) - left, rowBoundary(y + h) - top);
    }

    /** True if the block lies completely inside the grid and is at least one cell big. */
    public boolean contains(int x, int y, int w, int h) {
        return x >= 0 && y >= 0 && w >= 1 && h >= 1 && (long) x + w <= GridSize.COLUMNS && (long) y + h <= rows();
    }
}
