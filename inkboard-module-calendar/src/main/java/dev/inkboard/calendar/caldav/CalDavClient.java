package dev.inkboard.calendar.caldav;

import dev.inkboard.calendar.http.CalendarFetchException;
import dev.inkboard.calendar.http.CalendarFetchException.Failure;
import dev.inkboard.calendar.http.CalendarHttp;
import dev.inkboard.calendar.http.CalendarHttpRequest;
import dev.inkboard.calendar.http.CalendarHttpResponse;
import dev.inkboard.calendar.http.Credentials;
import dev.inkboard.spi.net.UrlRedaction;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * CalDAV client for one calendar collection: {@code REPORT calendar-query} with a VEVENT
 * time-range filter, {@code Depth: 1}, optional Basic auth. Tested against the answer format of SOGo
 * (mailcow), e.g. {@code https://mail.example.org/SOGo/dav/<user>/Calendar/personal/}.
 *
 * <p>The server returns every event that has at least one occurrence in the range, recurring
 * events as master plus overrides; the expansion is done locally ({@code CalendarExpander}), because
 * the optional server-side {@code <C:expand>} is not reliably implemented.
 */
public final class CalDavClient {

    private static final DateTimeFormatter UTC_BASIC =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);

    private final CalendarHttp http;
    private final Clock clock;

    public CalDavClient(CalendarHttp http, Clock clock) {
        this.http = Objects.requireNonNull(http, "http");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Queries all events overlapping [{@code from}, {@code to}).
     *
     * @param collection  calendar collection URL; a missing trailing slash is added
     * @param credentials Basic auth credentials or {@code null}
     * @throws CalendarFetchException on HTTP errors (401 {@link Failure#UNAUTHORIZED}, 403, 404,
     *         405/501 {@link Failure#NOT_CALDAV}, ...), transport errors and malformed answers
     */
    public CalDavResult query(URI collection, Credentials credentials, Instant from, Instant to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (!to.isAfter(from)) {
            throw new IllegalArgumentException("'to' must be after 'from'");
        }
        URI target = collectionUri(collection);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Depth", "1");
        headers.put("Content-Type", "application/xml; charset=utf-8");
        headers.put("Accept", "application/xml, text/xml");
        headers.put("Prefer", "return=minimal");
        if (credentials != null) {
            headers.put("Authorization", credentials.basicAuthorization());
        }
        CalendarHttpResponse response = http.execute(
                new CalendarHttpRequest("REPORT", target, headers, calendarQuery(from, to)));
        int status = response.status();
        if (status == 405 || status == 501) {
            throw new CalendarFetchException(Failure.NOT_CALDAV, "The server does not accept a CalDAV REPORT at "
                    + UrlRedaction.redact(target) + " (HTTP " + status + "); is this the URL of a calendar collection?", status, null);
        }
        if (status != 207 && status != 200) {
            throw CalendarFetchException.forStatus(status, "CalDAV REPORT " + UrlRedaction.redact(target), target,
                    response.uri());
        }
        MultistatusParser.Parsed parsed;
        try {
            parsed = MultistatusParser.parse(response.body(), response.uri());
        } catch (CalendarFetchException e) {
            if (status == 200) {
                throw new CalendarFetchException(Failure.NOT_CALDAV, "The server answered the CalDAV REPORT at "
                        + UrlRedaction.redact(target) + " with HTTP 200 but no multistatus; is this a calendar collection?", status, e);
            }
            throw e;
        }
        return new CalDavResult(target, parsed.resources(), parsed.skipped(), clock.instant());
    }

    /** Collection URL with a trailing slash, so that relative hrefs resolve inside the collection. */
    static URI collectionUri(URI collection) {
        Objects.requireNonNull(collection, "collection");
        String path = collection.getRawPath();
        if (path == null || path.isEmpty()) {
            return collection.resolve("/");
        }
        if (path.endsWith("/") || path.toLowerCase(Locale.ROOT).endsWith(".ics")) {
            return collection;
        }
        String s = collection.toString();
        int cut = s.length();
        if (collection.getRawFragment() != null) {
            cut = s.indexOf('#');
        }
        if (collection.getRawQuery() != null) {
            cut = Math.min(cut, s.indexOf('?'));
        }
        return URI.create(s.substring(0, cut) + "/" + s.substring(cut));
    }

    /** RFC 4791 section 7.8 calendar-query with getetag, calendar-data and a VEVENT time-range. */
    static String calendarQuery(Instant from, Instant to) {
        return """
                <?xml version="1.0" encoding="utf-8"?>
                <C:calendar-query xmlns:D="DAV:" xmlns:C="urn:ietf:params:xml:ns:caldav">
                  <D:prop>
                    <D:getetag/>
                    <C:calendar-data/>
                  </D:prop>
                  <C:filter>
                    <C:comp-filter name="VCALENDAR">
                      <C:comp-filter name="VEVENT">
                        <C:time-range start="%s" end="%s"/>
                      </C:comp-filter>
                    </C:comp-filter>
                  </C:filter>
                </C:calendar-query>
                """.formatted(UTC_BASIC.format(from), UTC_BASIC.format(to));
    }
}
