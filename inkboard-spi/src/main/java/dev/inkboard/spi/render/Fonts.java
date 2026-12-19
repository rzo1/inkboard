package dev.inkboard.spi.render;

import java.awt.Font;

/**
 * The fonts of rendered output. Only the bundled font is used, never a system font, so images
 * look the same on every machine.
 */
public interface Fonts {

    /** The regular face in the given size (pixels). */
    Font regular(float size);

    /** The bold face in the given size (pixels). */
    Font bold(float size);
}
