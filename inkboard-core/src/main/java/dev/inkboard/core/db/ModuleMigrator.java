package dev.inkboard.core.db;

import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.spi.InkboardModule;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;

/**
 * Runs the Flyway migrations of all discovered modules, one module after the other.
 *
 * <p>Each module is an independent Flyway "project" inside the same schema: own location, own
 * history table (see {@link MigrationPlan}). Because the schema is not empty any more when the
 * second module runs, Flyway is told to baseline at version 0. All real migrations (V1 and up)
 * are still applied.
 */
@ApplicationScoped
public class ModuleMigrator {

    private static final Logger LOG = LogManager.getLogger(ModuleMigrator.class);

    private final Iterable<? extends InkboardModule> modules;
    private final DataSource dataSource;

    /** For the CDI client proxy only. */
    protected ModuleMigrator() {
        this.modules = null;
        this.dataSource = null;
    }

    /** Migrations run on the DataSource outside of JTA: DDL must not be part of a JTA transaction. */
    @Inject
    public ModuleMigrator(ModuleRegistry registry, DataSources dataSources) {
        this(registry.modules(), dataSources.unmanaged());
    }

    ModuleMigrator(Iterable<? extends InkboardModule> modules, DataSource dataSource) {
        this.modules = modules;
        this.dataSource = dataSource;
    }

    private volatile boolean migrated;
    private volatile Map<String, Integer> lastRun = Map.of();

    /**
     * Migrates all modules. Safe to call again: already applied migrations are skipped.
     *
     * @return number of migrations applied by this call, per module id, in execution order
     * @throws RuntimeException if a migration fails; {@link #isMigrated()} is false afterwards
     */
    public synchronized Map<String, Integer> migrateAll() {
        migrated = false;
        List<ModuleMigration> plan = MigrationPlan.of(modules);
        // Flyway resolves "classpath:" locations through this class loader. Inside TomEE the
        // thread context class loader is the web application's, which sees all module jars.
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();

        Map<String, Integer> applied = new LinkedHashMap<>();
        for (ModuleMigration step : plan) {
            if (step.location() == null) {
                // a module that does not ship migrations (yet): nothing to do, no history table
                applied.put(step.moduleId(), 0);
                LOG.info("Module '{}': no migrations", step.moduleId());
                continue;
            }
            if (!hasLocation(classLoader, step.location())) {
                // also a deployment problem reported by InkboardExtension; never skip silently
                throw new IllegalStateException("Module '" + step.moduleId() + "': migration location '"
                        + step.location() + "' is not on the classpath");
            }
            MigrateResult result = Flyway.configure(classLoader)
                    .dataSource(dataSource)
                    .locations("classpath:" + step.location())
                    .table(step.historyTable())
                    .baselineOnMigrate(true)
                    .baselineVersion("0")
                    .validateMigrationNaming(true)
                    .cleanDisabled(true)
                    .load()
                    .migrate();
            applied.put(step.moduleId(), result.migrationsExecuted);
            LOG.info("Module '{}': {} migration(s) applied from {}, schema version {}",
                    step.moduleId(), result.migrationsExecuted, step.location(),
                    result.targetSchemaVersion == null ? "unchanged" : result.targetSchemaVersion);
        }
        lastRun = Map.copyOf(applied);
        migrated = true;
        return applied;
    }

    private static boolean hasLocation(ClassLoader classLoader, String location) {
        try {
            return classLoader.getResources(location).hasMoreElements();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot look up migration location " + location, e);
        }
    }

    /** True once all modules have been migrated successfully in this process. */
    public boolean isMigrated() {
        return migrated;
    }

    /** Result of the last successful {@link #migrateAll()}. */
    public Map<String, Integer> lastRun() {
        return lastRun;
    }
}
