package dev.inkboard.calendar.ics;

import dev.inkboard.calendar.http.CalendarFetchException;
import dev.inkboard.calendar.http.CalendarFetchException.Failure;
import dev.inkboard.calendar.http.CalendarHttp;
import dev.inkboard.calendar.http.CalendarHttpRequest;
import dev.inkboard.calendar.http.CalendarHttpResponse;
import dev.inkboard.calendar.http.Credentials;
import dev.inkboard.spi.net.UrlRedaction;
import java.net.URI;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Fetches a plain ICS subscription with a conditional GET ({@code If-None-Match} with the last
 * ETag, {@code If-Modified-Since} with the last {@code Last-Modified}); {@code 304} means unchanged.
 * {@code webcal://} URLs are fetched over https.
 */
public final class IcsClient {

    private final CalendarHttp http;
    private final Clock clock;

    public IcsClient(CalendarHttp http, Clock clock) {
        this.http = Objects.requireNonNull(http, "http");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @param url          feed URL ({@code http}, {@code https}, {@code webcal}, {@code webcals})
     * @param credentials  Basic auth or {@code null}
     * @param etag         ETag of the cached copy or {@code null}/empty
     * @param lastModified Last-Modified of the cached copy or {@code null}/empty
     * @throws CalendarFetchException on HTTP errors, transport errors, and if a 200 answer is no
     *         iCalendar document ({@link Failure#INVALID_RESPONSE}, e.g. an HTML login page)
     */
    public IcsFetchResult fetch(URI url, Credentials credentials, String etag, String lastModified) {
        URI target = SubscriptionUrls.normalize(Objects.requireNonNull(url, "url"));
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "text/calendar, text/plain;q=0.5, */*;q=0.1");
        if (etag != null && !etag.isBlank()) {
            headers.put("If-None-Match", etag.strip());
        }
        if (lastModified != null && !lastModified.isBlank()) {
            headers.put("If-Modified-Since", lastModified.strip());
        }
        if (credentials != null) {
            headers.put("Authorization", credentials.basicAuthorization());
        }
        CalendarHttpResponse response = http.execute(CalendarHttpRequest.get(target, headers));
        String newEtag = response.header("etag");
        String newLastModified = response.header("last-modified");
        if (response.status() == 304) {
            return new IcsFetchResult.NotModified(target,
                    newEtag != null ? newEtag : etag,
                    newLastModified != null ? newLastModified : lastModified,
                    clock.instant());
        }
        if (response.status() != 200) {
            throw CalendarFetchException.forStatus(response.status(), "GET " + UrlRedaction.redact(target), target,
                    response.uri());
        }
        if (!looksLikeICalendar(response.body())) {
            String contentType = response.header("content-type");
            throw new CalendarFetchException(Failure.INVALID_RESPONSE, "The answer of " + UrlRedaction.redact(target)
                    + " is not an iCalendar feed (Content-Type: " + (contentType == null ? "none" : contentType)
                    + ")", 200, null);
        }
        return new IcsFetchResult.Modified(target, response.body(), newEtag, newLastModified, clock.instant());
    }

    static boolean looksLikeICalendar(String body) {
        // same criterion as ICalReader: anything else (HTML login page, JSON error) is rejected
        return body != null && body.toUpperCase(Locale.ROOT).contains("BEGIN:VCALENDAR");
    }
}
