package dev.inkboard.weather.warnings;

import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.http.FetchResult;
import dev.inkboard.weather.http.HttpFetcher;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.Objects;
import java.util.function.Function;

/**
 * The warnings of a point from DWD's GeoServer WFS ({@link WfsQuery}) through the module's {@link HttpFetcher}
 * (shared outbound client: SSRF guard, one deadline over the whole exchange including the body, size limit),
 * parsed ({@link WarningsParser}) and deduplicated ({@link WarningMerger}). The WFS sends no validators, so every
 * request is unconditional.
 */
public final class DwdWarningsSource implements WarningsSource {

    private final HttpFetcher http;
    private final Function<LocationKey, URI> uris;
    private final Clock clock;

    public DwdWarningsSource(HttpFetcher http, Function<LocationKey, URI> uris, Clock clock) {
        this.http = Objects.requireNonNull(http, "http");
        this.uris = Objects.requireNonNull(uris, "uris");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public WarningSet fetch(LocationKey location) throws IOException {
        URI uri = uris.apply(location);
        FetchResult result = http.fetch(uri, CacheValidators.NONE);
        if (!(result instanceof FetchResult.Body body)) {
            throw new FetchException("HTTP 304 for an unconditional request to " + uri, 304);
        }
        return new WarningSet(clock.instant(), WarningMerger.merge(WarningsParser.parse(body.content())));
    }
}
