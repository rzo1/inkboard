package dev.inkboard.app.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.tomee.embedded.Configuration;
import org.apache.tomee.embedded.Container;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M0 round 1.
 *
 * <p>Originally (M0, embedded file database): {@code WEB-INF/resources.xml} used the bare placeholder
 * {@code ${inkboard.data.dir}} without a default; with the system property unset TomEE stripped the
 * placeholder syntax and the pool got a JDBC URL with the literal path {@code inkboard.data.dir/...}; the
 * deployment died while the server process stayed up and answered 404 on every path, /health included.
 *
 * <p>Since M6c the database is PostgreSQL and the data directory is no longer part of the JDBC URL, but the
 * DataSource's properties provider still resolves both (data directory and {@code INKBOARD_DB_*}) through
 * MicroProfile Config. The test pins: whatever happens with an unset data directory (a default, or an
 * explicit error naming the setting), no unresolved placeholder and no placeholder key used as a literal
 * path reaches the configuration, and the unusable default is reported naming {@code INKBOARD_DATA_DIR}.
 */
class DataDirUnsetIT {

    @Test
    void unsetDataDirMustNotDegenerateIntoALiteralPlaceholderPath() throws Exception {
        // Round 2: isolation. With the property cleared the application falls back to the build's
        // environment variable or to /data. This test must never deploy the working tree against a
        // developer's real data directory (migrations would run there) nor create /data on a
        // machine where that is possible (e.g. a root build inside a container).
        Path defaultDir = Path.of("/data");
        assumeTrue(System.getenv("INKBOARD_DATA_DIR") == null,
                "INKBOARD_DATA_DIR is set in the build environment");
        assumeTrue(!Files.exists(defaultDir) && !Files.isWritable(defaultDir.getParent()),
                "/data exists or could be created by this build");

        File war = new File(System.getProperty("inkboard.it.war"));
        assertThat(war).isFile();
        Path work = Files.createDirectories(Path.of(System.getProperty("inkboard.it.workdir")));

        String previous = System.clearProperty("inkboard.data.dir");
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        PrintStream capture = new PrintStream(captured, true, StandardCharsets.UTF_8);
        StringWriter failure = new StringWriter();
        System.setOut(capture);
        System.setErr(capture);
        try {
            Configuration configuration = new Configuration().randomHttpPort();
            configuration.setDir(Files.createTempDirectory(work, "tomee-adv-").toString());
            configuration.property("tomee.mp.scan", "all");
            try (Container container = new Container(configuration)) {
                container.deploy("", war, true);
            } catch (Exception | Error e) {
                e.printStackTrace(new PrintWriter(failure, true));
            }
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
            if (previous != null) {
                System.setProperty("inkboard.data.dir", previous);
            }
        }

        String everything = captured.toString(StandardCharsets.UTF_8) + failure;
        assertThat(everything)
                .as("configuration built from an unresolved placeholder")
                .doesNotContain("inkboard.data.dir/")
                .doesNotContain("${inkboard.data.dir}")
                .doesNotContain("${inkboard.db.")
                .doesNotContain("${INKBOARD_");
        // the assumptions above guarantee that the default /data is not usable here: one clear line
        assertThat(everything).contains("Inkboard cannot start").contains("INKBOARD_DATA_DIR");
    }
}
