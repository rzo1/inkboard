package dev.inkboard.core.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DataDirTest {

    private static Function<String, Optional<String>> config(Map<String, String> values) {
        return key -> Optional.ofNullable(values.get(key));
    }

    @AfterEach
    void clearProperty() {
        System.clearProperty(DataDir.PROPERTY);
    }

    @Test
    void defaultsToSlashData() {
        assertThat(DataDir.DEFAULT).isEqualTo("/data");
        assertThat(DataDir.resolve(config(Map.of()))).isEqualTo(Path.of("/data").toAbsolutePath());
    }

    @Test
    void blankValueCountsAsUnset() {
        assertThat(DataDir.resolve(config(Map.of(DataDir.PROPERTY, "   "))))
                .isEqualTo(Path.of("/data").toAbsolutePath());
    }

    @Test
    void configuredValueIsTrimmedAndMadeAbsoluteAndNormalized(@TempDir Path temp) {
        assertThat(DataDir.resolve(config(Map.of(DataDir.PROPERTY, " " + temp + "/a/../b "))))
                .isEqualTo(temp.resolve("b"));
        assertThat(DataDir.resolve(config(Map.of(DataDir.PROPERTY, "relative/dir"))))
                .isAbsolute()
                .isEqualTo(Path.of("relative/dir").toAbsolutePath());
    }

    @Test
    void invalidPathIsReportedWithTheSettingName() {
        assertThatThrownBy(() -> DataDir.resolve(config(Map.of(DataDir.PROPERTY, "bad\0path"))))
                .isInstanceOf(DataDirException.class)
                .hasMessageContaining("INKBOARD_DATA_DIR")
                .hasMessageContaining("inkboard.data.dir");
    }

    @Test
    void aSemicolonIsRejectedWithTheSettingName() {
        assertThatThrownBy(() -> DataDir.resolve(config(Map.of(DataDir.PROPERTY, "/x/semi;TRACE_LEVEL_FILE=3"))))
                .isInstanceOf(DataDirException.class)
                .hasMessageContaining("'/x/semi;TRACE_LEVEL_FILE=3'")
                .hasMessageContaining("semicolon")
                .hasMessageContaining("INKBOARD_DATA_DIR")
                .hasMessageContaining("inkboard.data.dir");
    }

    @Test
    void theKeyIsTheOneMicroProfileConfigMapsTheEnvironmentVariableTo() {
        // MicroProfile Config 3.1, "Environment Variables Mapping Rules": non-alphanumeric
        // characters become '_', then upper case. That the server really reads the variable is
        // proven on the real distribution in DistributionIT.
        assertThat(DataDir.PROPERTY.replaceAll("[^A-Za-z0-9]", "_").toUpperCase(java.util.Locale.ROOT))
                .isEqualTo(DataDir.ENV_VARIABLE)
                .isEqualTo("INKBOARD_DATA_DIR");
    }

    @Test
    void resolveReadsTheSystemPropertyThroughMicroProfileConfig(@TempDir Path temp) {
        System.setProperty(DataDir.PROPERTY, temp.toString());

        assertThat(DataDir.resolve()).isEqualTo(temp.toAbsolutePath().normalize());
    }

    @Test
    void requireUsableCreatesMissingDirectories(@TempDir Path temp) {
        Path dir = temp.resolve("a/b");

        assertThat(DataDir.requireUsable(dir)).isSameAs(dir).isDirectory();
    }

    @Test
    void requireUsableFailsWithAMessageThatNamesPathAndSetting(@TempDir Path temp) throws Exception {
        Path file = Files.createFile(temp.resolve("file"));
        Path dir = file.resolve("data");

        assertThatThrownBy(() -> DataDir.requireUsable(dir))
                .isInstanceOf(DataDirException.class)
                .hasMessageContaining("'" + dir + "' cannot be created")
                .hasMessageContaining("environment variable INKBOARD_DATA_DIR")
                .hasMessageContaining("system property inkboard.data.dir")
                .hasMessageContaining("default is /data");
    }

    @Test
    void requireUsableRejectsAFile(@TempDir Path temp) throws Exception {
        Path file = Files.createFile(temp.resolve("file"));

        assertThatThrownBy(() -> DataDir.requireUsable(file))
                .isInstanceOf(DataDirException.class)
                .hasMessageContaining("INKBOARD_DATA_DIR");
    }

    /** M8 adversary r1: like the password file error, the message tells who the process is and who owns the path. */
    @Test
    void aDirectoryTheProcessCannotWriteNamesProcessIdsOwnerModeAndTheChownHint(@TempDir Path temp) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse("root".equals(System.getProperty("user.name")),
                "root may write anywhere");
        Path dir = Files.createDirectory(temp.resolve("readonly"));
        Files.setPosixFilePermissions(dir, java.nio.file.attribute.PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            assertThatThrownBy(() -> DataDir.requireUsable(dir))
                    .isInstanceOf(DataDirException.class)
                    .hasMessageContaining("'" + dir + "' is not a writable directory")
                    .hasMessageMatching("(?s).*process uid=\\d+ gid=\\d+; directory owner uid=\\d+ gid=\\d+ mode=r-xr-xr-x.*")
                    .hasMessageContaining("chown 568:568 <host path>")
                    .hasMessageContaining("INKBOARD_DATA_DIR");
            // a missing directory below it: the nearest existing parent is described
            Path below = dir.resolve("data");
            assertThatThrownBy(() -> DataDir.requireUsable(below))
                    .hasMessageContaining("'" + below + "' cannot be created")
                    .hasMessageContaining("the directory does not exist; nearest existing parent '" + dir
                            + "' owner uid=")
                    .hasMessageContaining("chown 568:568");
        } finally {
            Files.setPosixFilePermissions(dir, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
        }
    }
}
