package dev.inkboard.core.testsupport;

import dev.inkboard.spi.InkboardModule;
import jakarta.enterprise.context.ApplicationScoped;

/** A second module with its own V1/V2 migrations in {@code src/test/resources}. */
@ApplicationScoped
public class FixtureModule implements InkboardModule {

    @Override
    public String id() {
        return "fixture";
    }

    @Override
    public String migrationLocation() {
        return "db/migration/fixture";
    }
}
