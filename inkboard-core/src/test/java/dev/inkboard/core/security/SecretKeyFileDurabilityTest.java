package dev.inkboard.core.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The key file is written through a forced channel and linked complete; the directory entry is synced. */
class SecretKeyFileDurabilityTest {

    @Test
    void aCreatedKeyIsCompleteAndNoTemporaryFileIsLeft(@TempDir Path dir) throws Exception {
        Path file = dir.resolve(SecretKeyFile.FILE_NAME);
        byte[] key = SecretKeyFile.loadOrCreate(file);
        assertThat(key).hasSize(SecretKeyFile.KEY_BYTES);
        assertThat(Files.readAllBytes(file)).isEqualTo(key);
        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files.map(p -> p.getFileName().toString())).containsExactly(SecretKeyFile.FILE_NAME);
        }
        assertThat(SecretKeyFile.loadOrCreate(file)).as("never replaced").isEqualTo(key);
    }

    @Test
    void syncingADirectoryNeverFailsTheStart(@TempDir Path dir) {
        assertThatCode(() -> SecretKeyFile.syncDirectory(dir)).doesNotThrowAnyException();
        assertThatCode(() -> SecretKeyFile.syncDirectory(dir.resolve("missing"))).doesNotThrowAnyException();
    }
}
