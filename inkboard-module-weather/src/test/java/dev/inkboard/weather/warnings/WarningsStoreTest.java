package dev.inkboard.weather.warnings;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WarningsStoreTest {

    @TempDir
    Path dir;

    @Test
    void roundTrip() throws Exception {
        WarningsStore store = new WarningsStore(dir);
        WarningSet set = WarningFixtures.demoSet();
        store.save(WarningFixtures.LAUFFEN, set);
        assertThat(store.fileFor(WarningFixtures.LAUFFEN).getFileName().toString())
                .isEqualTo("dwd-warnings-49.070_9.150.json");
        assertThat(store.load(WarningFixtures.LAUFFEN)).contains(set);
    }

    @Test
    void anEmptySetRoundTrips() throws Exception {
        WarningsStore store = new WarningsStore(dir);
        WarningSet set = new WarningSet(Instant.parse("2026-12-08T12:00:00Z"), List.of());
        store.save(WarningFixtures.LAUFFEN, set);
        assertThat(store.load(WarningFixtures.LAUFFEN)).contains(set);
    }

    @Test
    void missingCorruptOrForeignFilesAreIgnored() throws Exception {
        WarningsStore store = new WarningsStore(dir);
        assertThat(store.load(WarningFixtures.LAUFFEN)).isEmpty();
        Files.writeString(store.fileFor(WarningFixtures.LAUFFEN), "{\"format\":", StandardCharsets.UTF_8);
        assertThat(store.load(WarningFixtures.LAUFFEN)).isEmpty();
        LocationKey other = new LocationKey(52.52, 13.4);
        store.save(other, WarningFixtures.demoSet());
        Files.copy(store.fileFor(other), store.fileFor(WarningFixtures.LAUFFEN),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        assertThat(store.load(WarningFixtures.LAUFFEN)).isEmpty();
    }
}
