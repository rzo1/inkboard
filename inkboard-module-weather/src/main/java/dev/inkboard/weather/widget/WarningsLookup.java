package dev.inkboard.weather.widget;

import dev.inkboard.spi.render.RenderContext;

/**
 * Finds the DWD warnings of a render (the target's location). Implementations return at once from memory (or a
 * local file): never fetch, never wait for a refresh.
 */
@FunctionalInterface
public interface WarningsLookup {

    WarningsData lookup(RenderContext ctx);
}
