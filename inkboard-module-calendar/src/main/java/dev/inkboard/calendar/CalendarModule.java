package dev.inkboard.calendar;

import dev.inkboard.spi.InkboardModule;
import dev.inkboard.spi.ModuleIds;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * The calendar module: CalDAV and ICS subscriptions (each owned by a person or shared), an event cache
 * in the database, a refresh scheduler and the widgets {@code calendar.agenda}, {@code calendar.today}
 * and {@code calendar.week}, which render only from the cache.
 */
@ApplicationScoped
public class CalendarModule implements InkboardModule {

    public static final String ID = "calendar";

    /** Name of the module's JPA persistence unit ({@code META-INF/persistence.xml}). */
    public static final String PERSISTENCE_UNIT = "inkboard-calendar";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String migrationLocation() {
        return ModuleIds.defaultMigrationLocation(ID);
    }
}
