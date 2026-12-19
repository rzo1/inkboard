package dev.inkboard.weather.http;

import java.net.URI;

/**
 * Module-local HTTP GET abstraction, so that parsers, caches and the refresh logic are testable without
 * network. The production implementation is {@link OutboundHttpFetcher} (shared SPI client); tests use fakes.
 */
@FunctionalInterface
public interface HttpFetcher {

    /**
     * Performs a GET request.
     *
     * @param uri        absolute http(s) URI
     * @param validators validators of the cached copy ({@link CacheValidators#NONE} for an unconditional request)
     * @return the body (HTTP 200) or {@link FetchResult.NotModified} (HTTP 304)
     * @throws FetchException on transport errors, timeouts, oversized bodies and any other status code
     */
    FetchResult fetch(URI uri, CacheValidators validators) throws FetchException;
}
