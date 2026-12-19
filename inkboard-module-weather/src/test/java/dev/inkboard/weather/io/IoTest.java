package dev.inkboard.weather.io;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IoTest {

    @TempDir
    Path dir;

    @Test
    void limitedStreamAllowsExactlyTheLimit() throws IOException {
        assertThat(LimitedInputStream.readAll(new ByteArrayInputStream(new byte[10]), 10, "x")).hasSize(10);
        assertThat(LimitedInputStream.readAll(InputStream.nullInputStream(), 0, "x")).isEmpty();
    }

    @Test
    void limitedStreamFailsOneByteBeyondTheLimit() {
        assertThatThrownBy(() -> LimitedInputStream.readAll(new ByteArrayInputStream(new byte[11]), 10, "thing"))
                .isInstanceOf(LimitedInputStream.LimitExceededException.class)
                .hasMessage("thing exceeds the limit of 10 bytes");
    }

    @Test
    void limitedStreamCountsSingleByteReadsAndSkips() throws IOException {
        try (LimitedInputStream in = new LimitedInputStream(new ByteArrayInputStream(new byte[5]), 3, "x")) {
            assertThat(in.read()).isZero();
            assertThat(in.skip(2)).isEqualTo(2);
            assertThat(in.count()).isEqualTo(3);
            assertThatThrownBy(in::read).isInstanceOf(LimitedInputStream.LimitExceededException.class);
        }
    }

    @Test
    void limitedStreamNeverReadsFarBeyondTheLimit() throws IOException {
        // an endless stream must be stopped right after the limit
        InputStream endless = new InputStream() {
            @Override
            public int read() {
                return 0;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                return len;
            }
        };
        LimitedInputStream in = new LimitedInputStream(endless, 1000, "x");
        assertThatThrownBy(() -> in.readAllBytes()).isInstanceOf(LimitedInputStream.LimitExceededException.class);
        assertThat(in.count()).isEqualTo(1001);
    }

    @Test
    void atomicWriteCreatesDirectoriesAndReplacesWithoutLeftovers() throws IOException {
        Path target = dir.resolve("sub/dir/file.txt");

        AtomicFiles.write(target, "one".getBytes());
        AtomicFiles.write(target, "two".getBytes());

        assertThat(target).hasContent("two");
        try (Stream<Path> files = Files.list(target.getParent())) {
            assertThat(files).containsExactly(target);
        }
    }

    @Test
    void failedAtomicWriteLeavesTheOldFileAndNoTemporaryFile() throws IOException {
        Path target = dir.resolve("file.txt");
        AtomicFiles.write(target, "old".getBytes());
        // a directory in place of the target cannot be replaced by a file move
        Path blocked = dir.resolve("blocked");
        Files.createDirectories(blocked.resolve("child"));

        assertThatThrownBy(() -> AtomicFiles.write(blocked, "new".getBytes())).isInstanceOf(IOException.class);

        assertThat(target).hasContent("old");
        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files).containsExactlyInAnyOrder(target, blocked);
        }
    }
}
