package dev.inkboard.transit;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.ModuleIds;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * The transit module: departure providers (EFA rapidJSON, DB OpenBoards), commutes per person with display
 * windows, a background prefetch into a short-lived cache (renders only read it), the widget
 * {@code transit.departures} and denser Kindle refreshes inside the windows.
 */
@ApplicationScoped
public class TransitModule implements InkboardModule {

    public static final String ID = "transit";

    /** Name of the module's JPA persistence unit ({@code META-INF/persistence.xml}). */
    public static final String PERSISTENCE_UNIT = "inkboard-transit";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String migrationLocation() {
        return ModuleIds.defaultMigrationLocation(ID);
    }
}
