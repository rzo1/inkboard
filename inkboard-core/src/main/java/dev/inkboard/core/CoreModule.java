package dev.inkboard.core;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.ModuleIds;
import jakarta.enterprise.context.ApplicationScoped;

/** The core registers itself as a module so that its migrations run like everybody else's. */
@ApplicationScoped
public class CoreModule implements InkboardModule {

    public static final String ID = "core";

    /** Name of the core's JPA persistence unit ({@code META-INF/persistence.xml}). */
    public static final String PERSISTENCE_UNIT = "inkboard-core";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String migrationLocation() {
        return ModuleIds.defaultMigrationLocation(ID);
    }
}
