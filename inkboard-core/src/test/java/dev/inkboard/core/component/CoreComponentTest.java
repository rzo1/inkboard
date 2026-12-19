package dev.inkboard.core.component;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.config.DataDirectory;
import dev.inkboard.core.db.DatabaseProbe;
import dev.inkboard.core.db.ModuleMigrator;
import dev.inkboard.core.module.ModuleRegistry;
import dev.inkboard.core.security.SecretKeyFile;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.spi.WidgetType;
import dev.inkboard.spi.db.Jdbc;
import jakarta.inject.Inject;
import java.util.List;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/** Startup of the core: module discovery, per-module migrations, readiness probe, data directory. */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class CoreComponentTest extends ComponentTestBase {

    @Inject
    private ModuleRegistry registry;

    @Inject
    private ModuleMigrator migrator;

    @Inject
    private DatabaseProbe probe;

    @Inject
    private DataDirectory dataDirectory;

    @Inject
    private Jdbc jdbc;

    @Test
    void modulesAndWidgetTypesAreDiscoveredThroughTheExtension() {
        assertThat(registry.moduleIds()).containsExactly("core", "fixture", "nomigrations");
        assertThat(registry.widgetTypes()).extracting(WidgetType::id).containsExactly(
                "core.battery", "core.clock", "core.text", "fixture.failing", "fixture.hello");
        assertThat(registry.widgetTypesOf("fixture")).extracting(WidgetType::id)
                .containsExactly("fixture.failing", "fixture.hello");
        assertThat(registry.widgetTypesOf("nomigrations")).isEmpty();
    }

    @Test
    void everyModuleWithMigrationsHasItsOwnHistoryTable() {
        assertThat(migrator.isMigrated()).isTrue();
        assertThat(migrator.lastRun()).containsEntry("core", 7).containsEntry("fixture", 2)
                .containsEntry("nomigrations", 0);
        List<String> tables = jdbc.query("SELECT table_name FROM information_schema.tables"
                + " WHERE table_schema = current_schema()", row -> row.getString(1));
        assertThat(tables).contains("flyway_schema_history_core", "flyway_schema_history_fixture", "fixture_item")
                .doesNotContain("flyway_schema_history", "flyway_schema_history_nomigrations");
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM \"flyway_schema_history_core\" WHERE \"success\" AND \"type\" = 'SQL'",
                row -> row.getInt(1))).contains(7);
    }

    @Test
    void migratingAgainIsANoOp() {
        assertThat(migrator.migrateAll()).containsEntry("core", 0).containsEntry("fixture", 0)
                .containsEntry("nomigrations", 0);
        assertThat(migrator.isMigrated()).isTrue();
    }

    @Test
    void theProbeReportsAReachableMigratedDatabase() {
        DatabaseProbe.Result result = probe.check();

        assertThat(result.ok()).isTrue();
        assertThat(result.reachable()).isTrue();
        assertThat(result.migrated()).isTrue();
        assertThat(result.error()).isNull();
        // the probe writes, but leaves nothing behind
        assertThat(jdbc.queryOne("SELECT COUNT(*) FROM core_probe", row -> row.getInt(1))).contains(0);
    }

    @Test
    void theProbeFailsWhenTheProbeTableCannotBeWritten() {
        jdbc.execute("ALTER TABLE core_probe ADD CONSTRAINT ck_core_probe_never CHECK (probe_value < 0)");
        try {
            DatabaseProbe.Result result = probe.check();
            assertThat(result.ok()).isFalse();
            assertThat(result.reachable()).isFalse();
        } finally {
            jdbc.execute("ALTER TABLE core_probe DROP CONSTRAINT ck_core_probe_never");
        }
        assertThat(probe.check().ok()).isTrue();
    }

    @Test
    void theDataDirectoryHoldsTheSecretKey() {
        assertThat(dataDirectory.path()).isEqualTo(DATA_DIR);
        assertThat(DATA_DIR.resolve(SecretKeyFile.FILE_NAME)).isRegularFile();
        assertThat(dataDirectory.resolve("x")).isEqualTo(DATA_DIR.resolve("x"));
    }
}
