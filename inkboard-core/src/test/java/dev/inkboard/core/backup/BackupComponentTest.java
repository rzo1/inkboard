package dev.inkboard.core.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.person.PersonData;
import dev.inkboard.core.person.PersonService;
import dev.inkboard.core.settings.SettingsService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.spi.security.SecretCipher;
import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;
import jakarta.inject.Inject;
import jakarta.json.Json;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The backup download (M6c): a consistent logical export that {@code psql} restores into a database of the
 * same schema, exactly as guide/operations.md describes it. The restore runs with the real {@code psql} of the test
 * server's container.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class BackupComponentTest extends ComponentTestBase {

    @Inject
    private BackupService backups;

    @Inject
    private PersonService persons;

    @Inject
    private TargetService targets;

    @Inject
    private SettingsService settings;

    @Inject
    private KindleService kindle;

    @Inject
    private SecretCipher cipher;

    @Inject
    private Jdbc jdbc;

    @Test
    void theBackupRestoresWithPsqlIntoAFreshDatabaseOfTheSameSchema() throws Exception {
        PostgreSQLContainer container = TestPostgres.container().orElse(null);
        assumeThat(container).as("restore check needs the test container's psql").isNotNull();
        seed();
        String original = text(backup());

        TestDatabase restored = TestPostgres.freshDatabase("restore");
        migrate(restored);
        // an installation that grew module by module has Flyway baseline rows a fresh one lacks (or vice
        // versa): not a schema difference
        new Jdbc(restored.dataSource()).update("INSERT INTO flyway_schema_history_core (installed_rank, version,"
                + " description, type, script, installed_by, execution_time, success) VALUES (100, '0',"
                + " '<< Flyway Baseline >>', 'BASELINE', '<< Flyway Baseline >>', 'test', 0, TRUE)");
        ExecResult result = restore(container, restored, original);

        assertThat(result.getExitCode()).as("psql: %s", result.getStderr()).isZero();
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        BackupService.of(restored.dataSource()).write(plain, Instant.parse("2026-12-06T12:00:00Z"));
        String again = text(plain.toByteArray());
        assertThat(withoutHeader(again)).isEqualTo(withoutHeader(original));
        assertThat(original).contains("Anna-Lena", "Küche \\\\ Flur\\tTab", "COPY core_person", "COPY core_widget")
                .doesNotContain("flyway_schema_history_core (");

        // the identity sequence is behind the restored ids: a new person gets a fresh id
        Jdbc restoredJdbc = new Jdbc(restored.dataSource());
        long maxId = restoredJdbc.queryOne("SELECT max(id) FROM core_person", row -> row.getLong(1)).orElseThrow();
        long newId = restoredJdbc.queryOne("INSERT INTO core_person (name, short_label, marker_tone, marker_style,"
                + " sort_order, created_ms, updated_ms) VALUES ('Neu', 'N', 0, 'square', 9, 0, 0) RETURNING id",
                row -> row.getLong(1)).orElseThrow();
        assertThat(newId).isGreaterThan(maxId);
    }

    @Test
    void aRestoreIntoADifferentSchemaVersionIsRefusedAndChangesNothing() throws Exception {
        PostgreSQLContainer container = TestPostgres.container().orElse(null);
        assumeThat(container).as("restore check needs the test container's psql").isNotNull();
        seed();
        String original = text(backup());

        TestDatabase other = TestPostgres.freshDatabase("newer");
        migrate(other);
        Jdbc otherJdbc = new Jdbc(other.dataSource());
        otherJdbc.update("INSERT INTO core_setting (setting_key, setting_value, updated_ms) VALUES ('keep', 'me', 0)");
        // an Inkboard with one more core migration
        otherJdbc.update("INSERT INTO flyway_schema_history_core (installed_rank, version, description, type, script,"
                + " installed_by, execution_time, success) VALUES (99, '99', 'future', 'SQL', 'V99__future.sql',"
                + " 'test', 0, TRUE)");

        ExecResult result = restore(container, other, original);

        assertThat(result.getExitCode()).isNotZero();
        assertThat(result.getStderr()).contains("schema of module core differs from the backup");
        assertThat(otherJdbc.query("SELECT setting_key FROM core_setting", row -> row.getString(1)))
                .containsExactly("keep");
    }

    @Test
    void copyValuesAreEscapedAndTablesComeAfterTheirParents() {
        StringBuilder line = new StringBuilder();
        BackupService.appendCopyValue(line, "a\\b\tc\nd\re");
        line.append('|');
        BackupService.appendCopyValue(line, null);
        assertThat(line).hasToString("a\\\\b\\tc\\nd\\re|\\N");

        assertThat(BackupService.order(List.of("core_widget", "core_page", "core_target", "aaa"),
                Map.of("core_widget", java.util.Set.of("core_page"), "core_page", java.util.Set.of("core_target"))))
                .containsExactly("aaa", "core_target", "core_page", "core_widget");
    }

    private void seed() {
        jdbc.update("DELETE FROM core_person");
        persons.create(PersonData.merge(null, Json.createReader(new StringReader(
                "{\"name\":\"Anna-Lena\",\"shortLabel\":\"AL\"}")).readObject()));
        persons.create(PersonData.merge(null, Json.createReader(new StringReader(
                "{\"name\":\"Ben\",\"shortLabel\":\"B\"}")).readObject()));
        String targetId = targets.createTarget(TargetData.defaults("Küche \\ Flur\tTab"),
                cipher.encrypt(kindle.newToken())).getId();
        targets.createPage(targetId, "Morgens", List.of(
                new WidgetData(null, "core.clock", 0, 0, 12, 3, "{\"text\":\"Zeile 1\\nZeile 2\"}")));
        targets.recordVisit(targetId, Telemetry.from(Map.of("battery", "57")), dev.inkboard.core.kindle.Playlist.Action.ROTATE);
        settings.put("backup.test", "Wert mit 'Quote' und \\ Backslash");
    }

    private byte[] backup() throws Exception {
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        backups.writeGzip(gz, Instant.parse("2026-12-06T12:00:00Z"));
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz.toByteArray()))) {
            return in.readAllBytes();
        }
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static String withoutHeader(String script) {
        return script.substring(script.indexOf("\\set ON_ERROR_STOP on"));
    }

    /** The schema an Inkboard of the same version creates: the core's and the fixture module's migrations. */
    private static void migrate(TestDatabase db) {
        for (String module : List.of("core", "fixture")) {
            Flyway.configure(BackupComponentTest.class.getClassLoader())
                    .dataSource(db.jdbcUrl(), db.user(), db.password())
                    .locations("classpath:db/migration/" + module)
                    .table("flyway_schema_history_" + module)
                    .baselineOnMigrate(true).baselineVersion("0")
                    .load().migrate();
        }
    }

    private static ExecResult restore(PostgreSQLContainer container, TestDatabase db, String script) throws Exception {
        String path = "/tmp/" + db.name() + ".sql";
        container.copyFileToContainer(Transferable.of(script.getBytes(StandardCharsets.UTF_8)), path);
        return container.execInContainer("psql", "-v", "ON_ERROR_STOP=1", "-U", db.user(), "-d", db.name(),
                "-f", path);
    }
}
