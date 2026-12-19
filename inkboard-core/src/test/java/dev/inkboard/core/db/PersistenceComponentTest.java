package dev.inkboard.core.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.TxProbeBean;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.settings.SettingsStore;
import jakarta.inject.Inject;
import java.util.List;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The real OpenJPA persistence unit of the core on the JTA-managed DataSource, with the schema
 * created by Flyway: container-managed transactions commit, roll back, and are shared between JPA
 * and the JDBC helper.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class PersistenceComponentTest extends ComponentTestBase {

    @Inject
    private SettingsStore settings;

    @Inject
    private TxProbeBean probe;

    @Inject
    private Jdbc jdbc;

    private List<String> keysLike(String prefix) {
        return jdbc.query("SELECT setting_key FROM core_setting WHERE setting_key LIKE ? ORDER BY setting_key",
                row -> row.getString(1), prefix + "%");
    }

    @Test
    void aServiceCallCommits() {
        settings.put("commit.key", "Grüße");

        // read back on a different connection through plain JDBC: it is really in the database
        assertThat(jdbc.queryOne("SELECT setting_value FROM core_setting WHERE setting_key = ?",
                row -> row.getString(1), "commit.key")).contains("Grüße");
        assertThat(settings.get("commit.key")).contains("Grüße");

        settings.put("commit.key", "changed");
        assertThat(settings.get("commit.key")).contains("changed");
        settings.remove("commit.key");
        assertThat(settings.get("commit.key")).isEmpty();
        assertThat(keysLike("commit.")).isEmpty();
    }

    @Test
    void anExceptionInAServiceRollsBackEverythingItDid() {
        assertThatThrownBy(() -> probe.storeThenFail("rollback.key"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("boom");

        assertThat(keysLike("rollback.")).isEmpty();
        assertThat(settings.get("rollback.key")).isEmpty();
    }

    @Test
    void jpaAndTheJdbcHelperShareOneTransaction() {
        // inside the transaction the JDBC helper sees the row JPA has flushed but not committed
        assertThat(probe.jpaAndJdbc("shared.jpa", "shared.jdbc", false))
                .containsExactly("shared.jdbc", "shared.jpa");
        assertThat(keysLike("shared.")).containsExactly("shared.jdbc", "shared.jpa");

        // and when the service fails, the JDBC row is rolled back together with the JPA row
        assertThatThrownBy(() -> probe.jpaAndJdbc("sharedfail.jpa", "sharedfail.jdbc", true))
                .isInstanceOf(IllegalStateException.class);
        assertThat(keysLike("sharedfail.")).isEmpty();
    }

    @Test
    void outsideATransactionTheJdbcHelperCommitsEachStatement() {
        jdbc.update("INSERT INTO core_setting (setting_key, setting_value, updated_ms) VALUES (?, ?, ?)",
                "auto.key", "v", 1L);
        assertThat(settings.get("auto.key")).contains("v");
        assertThat(jdbc.update("DELETE FROM core_setting WHERE setting_key = ?", "auto.key")).isEqualTo(1);
    }

    @Test
    void secretsAreStoredEncrypted() {
        settings.putSecret("secret.key", "CalDAV-Passwort äöü");

        String stored = jdbc.queryOne("SELECT setting_value FROM core_setting WHERE setting_key = ?",
                row -> row.getString(1), "secret.key").orElseThrow();
        assertThat(stored).startsWith("v1:").doesNotContain("CalDAV");
        assertThat(settings.getSecret("secret.key")).contains("CalDAV-Passwort äöü");
        assertThat(settings.withPrefix("secret.")).containsOnlyKeys("secret.key");
        settings.remove("secret.key");
    }

    @Test
    void openJpaDidNotCreateOrAlterAnyTable() {
        List<String> tables = jdbc.query(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = current_schema() ORDER BY 1",
                row -> row.getString(1));

        // exactly what the Flyway migrations of core and of the test module "fixture" create
        assertThat(tables).containsExactlyInAnyOrder("core_admin", "core_battery_sample", "core_page", "core_lock",
                "core_page_window", "core_person", "core_probe", "core_setting", "core_target", "core_widget",
                "fixture_item", "flyway_schema_history_core", "flyway_schema_history_fixture");
    }
}
