package dev.inkboard.weather.widget;

import dev.inkboard.spi.render.RenderContext;

/**
 * Finds the weather data of a render: station of the target (override or nearest) and the cached forecast.
 * Implementations must return at once from memory (or a local file): never fetch, never wait for a refresh.
 */
@FunctionalInterface
public interface WeatherLookup {

    WeatherData lookup(RenderContext ctx);
}
