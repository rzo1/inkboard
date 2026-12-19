package dev.inkboard.transit.http;

import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.http.OutboundHttpClient;
import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.spi.net.http.OutboundResponse;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * {@link TransitHttpClient} on the shared {@link OutboundHttpClient} of the SPI (SSRF guard with its DNS lookup
 * inside the deadline, HTTP/1.1, no proxy, neutral User-Agent, non-2xx bodies drained up to 16 KiB or dropped):
 * the transit limits (connect 5 s, one deadline of 10 s over the whole exchange including the body, 2 MiB,
 * {@code Accept-Encoding: gzip} with bounded decoding), <b>no redirects followed</b> (a 3xx is handed to the
 * provider, which reports it as {@code HTTP_STATUS}: the provider endpoints do not redirect, a redirect means a
 * wrong base URL), every request header except {@code Accept}/{@code Content-Type} treated as a secret, and failures
 * mapped to {@link TransitProviderException} (messages contain method and redacted URL only).
 */
public final class GuardedTransitHttpClient implements TransitHttpClient, AutoCloseable {

    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    /** Overall deadline of one exchange, body included. */
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(10);
    /** EFA departure monitor answers are about 60 KB for 25 departures; 2 MiB leaves plenty of room. */
    public static final long DEFAULT_MAX_BODY_BYTES = 2L * 1024 * 1024;

    private static final Set<String> PUBLIC_HEADERS = Set.of("accept", "content-type");

    private final OutboundHttpClient client;
    private final Duration requestTimeout;
    private final long maxBodyBytes;

    public GuardedTransitHttpClient(OutboundHttpClient client, Duration requestTimeout, long maxBodyBytes) {
        this.client = Objects.requireNonNull(client, "client");
        this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout");
        if (requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("requestTimeout must be positive");
        }
        if (maxBodyBytes <= 0) {
            throw new IllegalArgumentException("maxBodyBytes must be positive");
        }
        this.maxBodyBytes = maxBodyBytes;
    }

    /** Defaults (5 s connect, 10 s overall, 2 MiB) behind {@code guard}. */
    public static GuardedTransitHttpClient create(UrlGuard guard) {
        return new GuardedTransitHttpClient(OutboundHttpClient.create(guard, DEFAULT_CONNECT_TIMEOUT),
                DEFAULT_REQUEST_TIMEOUT, DEFAULT_MAX_BODY_BYTES);
    }

    /** The request as the shared client sends it; package-private for tests. */
    OutboundRequest toRequest(HttpRequestData request) {
        OutboundRequest outbound = OutboundRequest.of(request.method(), request.uri(), request.body())
                .header("Accept-Encoding", "gzip")
                .timeout(requestTimeout)
                .maxBodyBytes(maxBodyBytes)
                .maxRedirects(OutboundRequest.RETURN_REDIRECTS);
        for (Map.Entry<String, String> header : request.headers().entrySet()) {
            outbound = PUBLIC_HEADERS.contains(header.getKey().toLowerCase(java.util.Locale.ROOT))
                    ? outbound.header(header.getKey(), header.getValue())
                    : outbound.secretHeader(header.getKey(), header.getValue());
        }
        return outbound;
    }

    @Override
    public HttpResponseData send(HttpRequestData request) {
        OutboundResponse response;
        try {
            response = client.execute(toRequest(request));
        } catch (OutboundHttpException e) {
            throw translate(e);
        }
        return new HttpResponseData(response.status(), response.contentType(), response.body());
    }

    /** Maps a failure of the shared client to the provider's kinds. */
    static TransitProviderException translate(OutboundHttpException e) {
        return switch (e.kind()) {
            case BLOCKED -> new TransitProviderException(Kind.URL_REJECTED, e.getMessage());
            case TOO_LARGE -> new TransitProviderException(Kind.TOO_LARGE, e.getMessage());
            // the request was not sent (a pasted key with a line break): nothing about the value in the message
            case INVALID_REQUEST -> new TransitProviderException(Kind.NOT_CONFIGURED, e.getMessage());
            case INVALID_RESPONSE -> new TransitProviderException(Kind.PARSE, e.getMessage());
            // an expected end at shutdown: no cause, so the provider wrapper logs one line without a stack trace
            case ABORTED, TIMEOUT, INTERRUPTED -> new TransitProviderException(Kind.NETWORK, e.getMessage());
            case NETWORK, REDIRECT -> new TransitProviderException(Kind.NETWORK, e.getMessage(), e.getCause());
        };
    }

    /** Aborts every exchange still running (their callers fail at once with {@code NETWORK}); never waits. */
    @Override
    public void close() {
        client.close();
    }
}
