package dev.inkboard.waste.http;

import dev.inkboard.spi.net.UrlRedaction;
import dev.inkboard.spi.net.http.OutboundHttpException;
import dev.inkboard.spi.net.http.OutboundRequest;
import dev.inkboard.spi.net.http.OutboundResponse;
import dev.inkboard.waste.ical.IcsText;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;

/**
 * Fetches a waste calendar with a conditional GET ({@code If-None-Match} with the last ETag, {@code If-Modified-Since}
 * with the last {@code Last-Modified}; {@code 304} means unchanged), through {@link WasteHttp}: SSRF guard on every
 * hop, at most 5 redirects, Basic auth only to the same origin, one deadline of {@link #TIMEOUT} over the whole
 * exchange including the body, at most {@link #MAX_BODY_BYTES}.
 */
public final class IcsFetcher {

    /** One deadline over the whole fetch (guard, every redirect hop, headers and body). */
    public static final Duration TIMEOUT = Duration.ofSeconds(30);
    /** Waste calendars are small (a year of one street: tens of KiB); a whole district fits easily. */
    public static final long MAX_BODY_BYTES = 2L * 1024 * 1024;

    /** Outcome of a successful fetch. */
    public sealed interface Result permits Modified, NotModified {
    }

    /** A new document. */
    public record Modified(String text, String etag, String lastModified) implements Result {
    }

    /** {@code 304}: the stored document is still current. */
    public record NotModified(String etag, String lastModified) implements Result {
    }

    private final WasteHttp http;
    private final Duration timeout;

    public IcsFetcher(WasteHttp http) {
        this(http, TIMEOUT);
    }

    public IcsFetcher(WasteHttp http, Duration timeout) {
        this.http = Objects.requireNonNull(http, "http");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
    }

    /**
     * @param credentials Basic auth or {@code null}
     * @param etag        validator of the stored copy, or {@code null}
     * @param lastModified validator of the stored copy, or {@code null}
     * @throws WasteFetchException on transport and HTTP errors, and if a 200 answer is no iCalendar document
     */
    public Result fetch(URI url, Credentials credentials, String etag, String lastModified)
            throws WasteFetchException {
        OutboundRequest request = OutboundRequest.get(url)
                .header("Accept", "text/calendar, text/plain;q=0.5, */*;q=0.1")
                .ifNoneMatch(etag).ifModifiedSince(lastModified)
                .timeout(timeout).maxBodyBytes(MAX_BODY_BYTES).maxRedirects(OutboundRequest.MAX_REDIRECTS);
        if (credentials != null) {
            request = request.basicAuth(credentials.username(), credentials.password());
        }
        OutboundResponse response;
        try {
            response = http.execute(request);
        } catch (OutboundHttpException e) {
            throw translate(e);
        }
        if (response.isNotModified()) {
            return new NotModified(response.etag() != null ? response.etag() : etag,
                    response.lastModified() != null ? response.lastModified() : lastModified);
        }
        if (!response.isSuccess()) {
            throw new WasteFetchException(FetchFailure.forStatus(response.status()), "GET "
                    + UrlRedaction.redact(url) + " answered HTTP " + response.status(), response.status());
        }
        String text = IcsText.decode(response.body(), response.contentType());
        if (!IcsText.looksLikeICalendar(text)) {
            String type = response.contentType();
            throw new WasteFetchException(FetchFailure.INVALID_RESPONSE, "The answer of " + UrlRedaction.redact(url)
                    + " is not an iCalendar feed (Content-Type: " + (type == null ? "none" : cut(type)) + ")",
                    response.status());
        }
        return new Modified(text, response.etag(), response.lastModified());
    }

    static WasteFetchException translate(OutboundHttpException e) {
        FetchFailure failure = switch (e.kind()) {
            case BLOCKED -> FetchFailure.BLOCKED_URL;
            case REDIRECT -> FetchFailure.REDIRECT;
            case TIMEOUT -> FetchFailure.TIMEOUT;
            case TOO_LARGE -> FetchFailure.TOO_LARGE;
            case INVALID_RESPONSE -> FetchFailure.INVALID_RESPONSE;
            case INTERRUPTED -> FetchFailure.INTERRUPTED;
            case NETWORK, INVALID_REQUEST, ABORTED -> FetchFailure.NETWORK;
        };
        // the client's message: method and redacted URL only
        return new WasteFetchException(failure, e.getMessage(), e.status());
    }

    private static String cut(String text) {
        String flat = text.replaceAll("[^\\p{Print}]", "?");
        return flat.length() > 60 ? flat.substring(0, 60) + "…" : flat;
    }
}
