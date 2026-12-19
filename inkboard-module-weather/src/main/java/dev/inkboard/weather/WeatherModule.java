package dev.inkboard.weather;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.ModuleIds;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * Registers the weather module with the core: DWD MOSMIX forecasts, its migrations
 * ({@code db/migration/weather}) and the widgets {@code weather.current}, {@code weather.hourly} and
 * {@code weather.forecast}, plus {@code weather.sunmoon} (sun and moon, computed offline from the target's location);
 * DWD weather warnings and the widget {@code weather.warnings}.
 */
@ApplicationScoped
public class WeatherModule implements InkboardModule {

    public static final String ID = "weather";

    /** Name of the module's JPA persistence unit ({@code META-INF/persistence.xml} of this jar). */
    public static final String PERSISTENCE_UNIT = "inkboard-weather";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String migrationLocation() {
        return ModuleIds.defaultMigrationLocation(ID);
    }
}
