package dev.inkboard.calendar.http;

import dev.inkboard.calendar.http.CalendarFetchException.Failure;
import dev.inkboard.spi.net.http.OutboundHttpClient;
import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.spi.net.http.OutboundResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;

/**
 * {@link CalendarHttp} on the shared {@link OutboundHttpClient} of the SPI (SSRF guard on every hop, manual
 * redirects, one deadline over the whole fetch, HTTP/1.1, no proxy): the calendar's limits (30 s, 4 MiB, at most 5
 * redirects), the {@code Authorization} header as a secret (only sent again on the same origin), failures mapped to
 * {@link CalendarFetchException}, the body decoded to text ({@link BodyDecoder}: charset, BOM, byte-level unfolding
 * of iCalendar).
 */
public final class OutboundCalendarHttp implements CalendarHttp, AutoCloseable {

    /** One deadline for the whole fetch: guard, every redirect hop, each with its body. */
    public static final Duration TIMEOUT = Duration.ofSeconds(30);
    /** 4 MiB: parse memory grows with the body. */
    public static final long MAX_BODY_BYTES = 4L * 1024 * 1024;

    private final OutboundHttpClient client;
    private final Duration timeout;
    private final long maxBodyBytes;

    public OutboundCalendarHttp(OutboundHttpClient client) {
        this(client, TIMEOUT, MAX_BODY_BYTES);
    }

    public OutboundCalendarHttp(OutboundHttpClient client, Duration timeout, long maxBodyBytes) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.maxBodyBytes = maxBodyBytes;
    }

    @Override
    public CalendarHttpResponse execute(CalendarHttpRequest request) {
        OutboundRequest outbound = OutboundRequest.of(request.method(), request.uri(),
                        request.body() == null ? null : request.body().getBytes(StandardCharsets.UTF_8))
                .timeout(timeout).maxBodyBytes(maxBodyBytes).maxRedirects(OutboundRequest.MAX_REDIRECTS);
        for (Map.Entry<String, String> header : request.headers().entrySet()) {
            outbound = header.getKey().equalsIgnoreCase("Authorization")
                    ? outbound.secretHeader(header.getKey(), header.getValue())
                    : outbound.header(header.getKey(), header.getValue());
        }
        OutboundResponse response;
        try {
            response = client.execute(outbound);
        } catch (OutboundHttpException e) {
            throw translate(e);
        }
        return new CalendarHttpResponse(response.status(), response.uri(), response.headers(),
                BodyDecoder.decode(response.body(), response.contentType()));
    }

    /** Maps a failure of the shared client; the message is the client's (method and redacted URL only). */
    static CalendarFetchException translate(OutboundHttpException e) {
        Failure failure = switch (e.kind()) {
            case BLOCKED -> Failure.BLOCKED_URL;
            case REDIRECT -> Failure.REDIRECT;
            case TIMEOUT -> Failure.TIMEOUT;
            case TOO_LARGE -> Failure.TOO_LARGE;
            case INVALID_RESPONSE -> Failure.INVALID_RESPONSE;
            case INTERRUPTED -> Failure.INTERRUPTED;
            case NETWORK, INVALID_REQUEST, ABORTED -> Failure.NETWORK;
        };
        return new CalendarFetchException(failure, e.getMessage(), e.status(), e);
    }

    /** Aborts running fetches (application stop); a fetch cut short is retried after the next start. */
    @Override
    public void close() {
        client.close();
    }
}
