package dev.inkboard.spi;

/**
 * A size in grid cells. Pages use a grid of {@value #COLUMNS} columns; the number of rows follows
 * from the aspect ratio of the target.
 *
 * @param w width in columns, 1..{@value #COLUMNS}
 * @param h height in rows, at least 1
 */
public record GridSize(int w, int h) {

    /** Number of columns of every page grid. */
    public static final int COLUMNS = 12;

    public GridSize {
        if (w < 1 || w > COLUMNS || h < 1) {
            throw new IllegalArgumentException("Invalid grid size " + w + "x" + h);
        }
    }

    public static GridSize of(int w, int h) {
        return new GridSize(w, h);
    }
}
