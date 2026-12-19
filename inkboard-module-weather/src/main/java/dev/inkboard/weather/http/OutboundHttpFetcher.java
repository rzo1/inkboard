package dev.inkboard.weather.http;

import dev.inkboard.spi.net.http.OutboundHttpClient;
import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.spi.net.http.OutboundResponse;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;

/**
 * {@link HttpFetcher} on the shared {@link OutboundHttpClient} of the SPI (SSRF guard on every hop, manual
 * redirects, one deadline over the whole exchange including the body, HTTP/1.1, non-200 bodies drained or dropped):
 * the weather module's limits (30 s, 8 MiB, at most 5 redirects) and the conditional GET with
 * {@code If-None-Match} / {@code If-Modified-Since}; 200 is a body, 304 "not modified", every other status a
 * {@link FetchException} with that status.
 *
 * <p>Thread-safe. Close it when it is no longer needed (aborts running exchanges).
 */
public final class OutboundHttpFetcher implements HttpFetcher, AutoCloseable {

    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(30);
    /** 8 MiB: a single-station KMZ is about 20 KiB, the station catalog about 300 KiB. */
    public static final long DEFAULT_MAX_BODY_BYTES = 8L * 1024 * 1024;

    private final OutboundHttpClient client;
    private final Duration requestTimeout;
    private final long maxBodyBytes;

    /** Fetcher with the default deadline and size limit. */
    public OutboundHttpFetcher(OutboundHttpClient client) {
        this(client, DEFAULT_REQUEST_TIMEOUT, DEFAULT_MAX_BODY_BYTES);
    }

    public OutboundHttpFetcher(OutboundHttpClient client, Duration requestTimeout, long maxBodyBytes) {
        this.client = Objects.requireNonNull(client, "client");
        this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout");
        if (requestTimeout.isNegative() || requestTimeout.isZero()) {
            throw new IllegalArgumentException("requestTimeout must be positive");
        }
        if (maxBodyBytes <= 0) {
            throw new IllegalArgumentException("maxBodyBytes must be > 0");
        }
        this.maxBodyBytes = maxBodyBytes;
    }

    public long maxBodyBytes() {
        return maxBodyBytes;
    }

    /** The GET request for {@code uri}; package-private for tests (no network needed). */
    OutboundRequest request(URI uri, CacheValidators validators) {
        CacheValidators v = validators == null ? CacheValidators.NONE : validators;
        return OutboundRequest.get(Objects.requireNonNull(uri, "uri"))
                .header("Accept", "*/*")
                .ifNoneMatch(v.etag())
                .ifModifiedSince(v.lastModified())
                .timeout(requestTimeout)
                .maxBodyBytes(maxBodyBytes)
                .maxRedirects(OutboundRequest.MAX_REDIRECTS);
    }

    @Override
    public FetchResult fetch(URI uri, CacheValidators validators) throws FetchException {
        OutboundResponse response;
        try {
            response = client.execute(request(uri, validators));
        } catch (OutboundHttpException e) {
            // a body over the limit counts as status 200 (WeatherFailure.TOO_LARGE); the cause tells a timeout apart
            throw e.kind() == OutboundHttpException.Kind.TOO_LARGE
                    ? new FetchException(e.getMessage(), 200)
                    : new FetchException(e.getMessage(), e);
        }
        return toResult(uri, response, validators);
    }

    /** Turns a response into a {@link FetchResult}; package-private for tests. */
    static FetchResult toResult(URI uri, OutboundResponse response, CacheValidators previous) throws FetchException {
        CacheValidators sent = previous == null ? CacheValidators.NONE : previous;
        int status = response.status();
        if (status == 304) {
            if (sent.isEmpty()) {
                throw new FetchException("HTTP 304 for an unconditional request to " + uri, status);
            }
            return new FetchResult.NotModified(new CacheValidators(
                    response.etag() != null ? response.etag() : sent.etag(),
                    response.lastModified() != null ? response.lastModified() : sent.lastModified()));
        }
        if (status != 200) {
            throw new FetchException("HTTP " + status + " for " + uri, status);
        }
        return new FetchResult.Body(response.body(), new CacheValidators(response.etag(), response.lastModified()));
    }

    /** Aborts running exchanges and releases the client's threads. */
    @Override
    public void close() {
        client.close();
    }
}
