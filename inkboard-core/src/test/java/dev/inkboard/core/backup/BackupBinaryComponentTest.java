package dev.inkboard.core.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.spi.db.Jdbc;
import dev.inkboard.testsupport.TestDatabase;
import dev.inkboard.testsupport.TestPostgres;
import jakarta.inject.Inject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Random;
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
 * The backup of a table with {@code BYTEA} values (the photo module keeps its pictures in the database): the bytes
 * come back exactly after a {@code psql} restore, rows are streamed in key order. A table of its own database (this
 * class), created here because the shared fixture module's migrations must stay as they are.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class BackupBinaryComponentTest extends ComponentTestBase {

    private static final String TABLE = "CREATE TABLE fixture_blob (id VARCHAR(10) NOT NULL, data BYTEA NOT NULL, "
            + "CONSTRAINT pk_fixture_blob PRIMARY KEY (id))";

    @Inject
    private BackupService backups;

    @Inject
    private Jdbc jdbc;

    @Test
    void byteaValuesSurviveBackupAndRestoreExactly() throws Exception {
        PostgreSQLContainer container = TestPostgres.container().orElse(null);
        assumeThat(container).as("restore check needs the test container's psql").isNotNull();
        jdbc.execute(TABLE);
        Random random = new Random(42);
        byte[] big = new byte[3 * 1024 * 1024];
        random.nextBytes(big);
        byte[] small = {0, 1, '\\', '\t', '\n', (byte) 0xFF};
        // inserted out of key order: the export orders by the key
        jdbc.update("INSERT INTO fixture_blob (id, data) VALUES (?, ?)", "b", big);
        jdbc.update("INSERT INTO fixture_blob (id, data) VALUES (?, ?)", "a", small);

        String script = text(backup());
        assertThat(script).contains("COPY fixture_blob (id, data) FROM stdin;\na\t\\\\x000","\nb\t\\\\x");

        TestDatabase restored = TestPostgres.freshDatabase("restoreblob");
        for (String module : List.of("core", "fixture")) {
            Flyway.configure(BackupBinaryComponentTest.class.getClassLoader())
                    .dataSource(restored.jdbcUrl(), restored.user(), restored.password())
                    .locations("classpath:db/migration/" + module)
                    .table("flyway_schema_history_" + module)
                    .baselineOnMigrate(true).baselineVersion("0")
                    .load().migrate();
        }
        Jdbc target = new Jdbc(restored.dataSource());
        target.execute(TABLE);
        String path = "/tmp/" + restored.name() + ".sql";
        container.copyFileToContainer(Transferable.of(script.getBytes(StandardCharsets.UTF_8)), path);
        ExecResult result = container.execInContainer("psql", "-v", "ON_ERROR_STOP=1", "-U", restored.user(), "-d",
                restored.name(), "-f", path);

        assertThat(result.getExitCode()).as("psql: %s", result.getStderr()).isZero();
        assertThat(target.queryOne("SELECT data FROM fixture_blob WHERE id = 'b'", row -> row.getBytes(1)))
                .hasValueSatisfying(bytes -> assertThat(bytes).isEqualTo(big));
        assertThat(target.queryOne("SELECT data FROM fixture_blob WHERE id = 'a'", row -> row.getBytes(1)))
                .hasValueSatisfying(bytes -> assertThat(bytes).isEqualTo(small));
    }

    private byte[] backup() throws Exception {
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        backups.writeGzip(gz, Instant.parse("2026-12-19T12:00:00Z"));
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz.toByteArray()))) {
            return in.readAllBytes();
        }
    }

    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
