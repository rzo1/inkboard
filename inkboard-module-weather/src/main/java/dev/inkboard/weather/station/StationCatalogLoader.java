package dev.inkboard.weather.station;

import dev.inkboard.weather.dwd.DwdEndpoints;
import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchResult;
import dev.inkboard.weather.http.HttpFetcher;
import dev.inkboard.weather.io.AtomicFiles;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Downloads the station catalog and keeps the raw file in a cache directory (the data directory later).
 * The raw DWD file is cached rather than a re-serialization, so a parser fix applies to cached data too.
 *
 * <p>A download only replaces the cache if it parses to at least {@link #MIN_STATIONS} stations, so an
 * error page delivered with HTTP 200 never destroys a good cache.
 */
public final class StationCatalogLoader {

    public static final String FILE_NAME = "mosmix_stationskatalog.cfg";
    /** The real catalog has about 5,600 entries; anything below this is not a station catalog. */
    public static final int MIN_STATIONS = 100;
    /** Suggested refresh interval: the catalog changes a few times per year. */
    public static final Duration REFRESH_INTERVAL = Duration.ofDays(7);

    private static final System.Logger LOG = System.getLogger(StationCatalogLoader.class.getName());

    private final HttpFetcher fetcher;
    private final URI catalogUri;
    private final Path cacheFile;

    public StationCatalogLoader(HttpFetcher fetcher, Path cacheDir) {
        this(fetcher, DwdEndpoints.STATION_CATALOG, cacheDir);
    }

    public StationCatalogLoader(HttpFetcher fetcher, URI catalogUri, Path cacheDir) {
        this.fetcher = Objects.requireNonNull(fetcher, "fetcher");
        this.catalogUri = Objects.requireNonNull(catalogUri, "catalogUri");
        this.cacheFile = Objects.requireNonNull(cacheDir, "cacheDir").resolve(FILE_NAME);
    }

    public Path cacheFile() {
        return cacheFile;
    }

    /**
     * The cached catalog, or empty if there is none or it is unusable (logged at WARNING).
     */
    public Optional<StationCatalog> loadCached() {
        byte[] raw;
        try {
            raw = Files.readAllBytes(cacheFile);
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "Cannot read cached station catalog " + cacheFile + ": " + e);
            return Optional.empty();
        }
        StationCatalog catalog = StationCatalog.parse(raw);
        if (catalog.size() < MIN_STATIONS) {
            LOG.log(System.Logger.Level.WARNING, "Cached station catalog " + cacheFile + " has only "
                    + catalog.size() + " stations, ignoring it");
            return Optional.empty();
        }
        return Optional.of(catalog);
    }

    /** When the cache file was last written, if it exists. */
    public Optional<Instant> cachedAt() {
        try {
            return Optional.of(Files.getLastModifiedTime(cacheFile).toInstant());
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * Downloads and parses the catalog and, if it is plausible, replaces the cache atomically.
     *
     * @throws IOException if the download fails or the result is not a plausible catalog; the cache is
     *                     untouched in that case
     */
    public StationCatalog refresh() throws IOException {
        FetchResult result = fetcher.fetch(catalogUri, CacheValidators.NONE);
        if (!(result instanceof FetchResult.Body body)) {
            throw new IOException("Unexpected 304 for unconditional catalog request " + catalogUri);
        }
        byte[] raw = body.content();
        StationCatalogParser.Result parsed = StationCatalogParser.parse(raw);
        if (parsed.stations().size() < MIN_STATIONS) {
            throw new IOException("Station catalog from " + catalogUri + " has only " + parsed.stations().size()
                    + " parseable stations (" + parsed.skippedLines() + " lines skipped), keeping the cache");
        }
        AtomicFiles.write(cacheFile, raw);
        if (parsed.skippedLines() > 0) {
            LOG.log(System.Logger.Level.INFO, "Station catalog: " + parsed.skippedLines() + " malformed lines skipped");
        }
        return StationCatalog.of(parsed.stations());
    }
}
