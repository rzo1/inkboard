package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.config.DataDir;
import dev.inkboard.core.config.DataDirException;
import dev.inkboard.core.db.DataSourceProperties;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Adversary, M0 round 2 (MINOR; was opt-in while the defect existed, runs by default since the M1
 * fix: a semicolon is rejected by {@code DataDir}).
 *
 * <p>Originally (H2, until M6c) the data directory was pasted unescaped into the file database's JDBC URL,
 * where everything after the first {@code ;} is a list of settings, so the database ended up outside the
 * configured directory. Since M6c the database is PostgreSQL and no longer lives in the data directory;
 * {@code DataDir} still refuses a semicolon (the path also ends up in Java options and class paths). This
 * test keeps the guarantee that remains: such a value never starts the application half-way, it is refused
 * up front by the DataSource properties provider with a message that names the setting.
 */
class DataDirSemicolonTest {

    /** The value before the test (component tests of the same JVM set one): restored afterwards. */
    private String previous;

    @org.junit.jupiter.api.BeforeEach
    void rememberProperty() {
        previous = System.getProperty(DataDir.PROPERTY);
    }

    @AfterEach
    void restoreProperty() {
        if (previous == null) {
            System.clearProperty(DataDir.PROPERTY);
        } else {
            System.setProperty(DataDir.PROPERTY, previous);
        }
    }

    @Test
    void aSemicolonInTheDataDirectoryIsRefusedUpFront(@TempDir Path temp) {
        Path dataDir = temp.resolve("semi;TRACE_LEVEL_FILE=3");
        System.setProperty(DataDir.PROPERTY, dataDir.toString());

        assertThatThrownBy(() -> new DataSourceProperties().provides())
                .isInstanceOf(DataDirException.class)
                .hasMessageContaining("INKBOARD_DATA_DIR");
    }
}
