package dev.inkboard.waste;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.ModuleIds;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * The waste collection module: ICS subscriptions of municipal waste calendars (optional Basic auth) and manual
 * one-off pickups, keyword rules that map an event's SUMMARY to a waste type, a pickup cache in the database, a
 * daily refresh scheduler and the widget {@code waste.next}, which renders only from the cache.
 */
@ApplicationScoped
public class WasteModule implements InkboardModule {

    public static final String ID = "waste";

    /** Name of the module's JPA persistence unit ({@code META-INF/persistence.xml}). */
    public static final String PERSISTENCE_UNIT = "inkboard-waste";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String migrationLocation() {
        return ModuleIds.defaultMigrationLocation(ID);
    }
}
