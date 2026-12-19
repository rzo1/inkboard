package dev.inkboard.core.testsupport;

import dev.inkboard.spi.InkboardModule;
import jakarta.enterprise.context.ApplicationScoped;

/** A module that does not ship any migration yet (like the feature modules in M0). */
@ApplicationScoped
public class NoMigrationsModule implements InkboardModule {

    @Override
    public String id() {
        return "nomigrations";
    }

    @Override
    public String migrationLocation() {
        return null;
    }
}
