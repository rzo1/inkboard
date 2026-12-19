package dev.inkboard.weather.station;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.weather.TestFixtures;
import dev.inkboard.weather.dwd.DwdEndpoints;
import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.http.FetchResult;
import dev.inkboard.weather.http.HttpFetcher;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StationCatalogLoaderTest {

    @TempDir
    Path dir;

    private final List<URI> requested = new ArrayList<>();

    @Test
    void refreshDownloadsParsesAndCachesTheRawFile() throws IOException {
        byte[] raw = TestFixtures.bytes(TestFixtures.CATALOG);
        StationCatalogLoader loader = new StationCatalogLoader(serving(raw), dir);

        assertThat(loader.loadCached()).isEmpty();
        assertThat(loader.cachedAt()).isEmpty();

        StationCatalog catalog = loader.refresh();

        assertThat(requested).containsExactly(DwdEndpoints.STATION_CATALOG);
        assertThat(catalog.size()).isEqualTo(2860);
        assertThat(Files.readAllBytes(loader.cacheFile())).isEqualTo(raw);
        assertThat(loader.cachedAt()).isPresent();
        assertThat(loader.loadCached()).get().extracting(StationCatalog::size).isEqualTo(2860);
        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files).containsExactly(dir.resolve(StationCatalogLoader.FILE_NAME));
        }
    }

    @Test
    void implausibleDownloadDoesNotReplaceTheCache() throws IOException {
        byte[] raw = TestFixtures.bytes(TestFixtures.CATALOG);
        new StationCatalogLoader(serving(raw), dir).refresh();

        byte[] errorPage = "<html><body>Wartungsarbeiten</body></html>".getBytes(StandardCharsets.UTF_8);
        StationCatalogLoader loader = new StationCatalogLoader(serving(errorPage), dir);

        assertThatThrownBy(loader::refresh).isInstanceOf(IOException.class).hasMessageContaining("keeping the cache");
        assertThat(Files.readAllBytes(loader.cacheFile())).isEqualTo(raw);
        assertThat(loader.loadCached()).isPresent();
    }

    @Test
    void failedDownloadPropagatesAndKeepsTheCache() throws IOException {
        byte[] raw = TestFixtures.bytes(TestFixtures.CATALOG);
        new StationCatalogLoader(serving(raw), dir).refresh();

        HttpFetcher failing = (uri, v) -> {
            throw new FetchException("HTTP 503 for " + uri, 503);
        };
        StationCatalogLoader loader = new StationCatalogLoader(failing, dir);

        assertThatThrownBy(loader::refresh).isInstanceOf(FetchException.class);
        assertThat(loader.loadCached()).get().extracting(StationCatalog::size).isEqualTo(2860);
    }

    @Test
    void corruptCacheFileIsIgnored() throws IOException {
        StationCatalogLoader loader = new StationCatalogLoader(serving(new byte[0]), dir);
        Files.writeString(loader.cacheFile(), "nonsense");

        assertThat(loader.loadCached()).isEmpty();
    }

    @Test
    void unexpectedNotModifiedIsAnError() {
        HttpFetcher notModified = (uri, v) -> new FetchResult.NotModified(CacheValidators.NONE);
        assertThatThrownBy(() -> new StationCatalogLoader(notModified, dir).refresh()).isInstanceOf(IOException.class);
    }

    private HttpFetcher serving(byte[] body) {
        return (uri, validators) -> {
            requested.add(uri);
            assertThat(validators).isEqualTo(CacheValidators.NONE);
            return new FetchResult.Body(body, CacheValidators.NONE);
        };
    }
}
