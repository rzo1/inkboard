package dev.inkboard.calendar.http;

/**
 * The only way the calendar module talks HTTP. Production: {@link OutboundCalendarHttp} on the shared outbound
 * client of the SPI (SSRF guard on every hop, redirects, one deadline). Tests use fakes, so no test needs the
 * network.
 */
@FunctionalInterface
public interface CalendarHttp {

    /**
     * Executes the request. Any status code is a normal response; only transport problems throw.
     *
     * @throws CalendarFetchException on blocked URLs, timeouts, oversized bodies and network errors
     */
    CalendarHttpResponse execute(CalendarHttpRequest request);
}
