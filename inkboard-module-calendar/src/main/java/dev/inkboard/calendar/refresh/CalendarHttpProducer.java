package dev.inkboard.calendar.refresh;

import dev.inkboard.calendar.http.CalendarHttp;
import dev.inkboard.calendar.http.OutboundCalendarHttp;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.http.OutboundHttpClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;

/**
 * The HTTP stack of the calendar module, one per application: {@link OutboundCalendarHttp} on the shared
 * {@link OutboundHttpClient} of the SPI with the installation's SSRF guard (every hop checked, at most 5 redirects,
 * credentials only to the same origin, one deadline of 30 s over the whole fetch including the body, 4 MiB body
 * limit). Closed when the application stops, which aborts running fetches.
 */
@ApplicationScoped
public class CalendarHttpProducer {

    @Inject
    private UrlGuard guard;

    private OutboundCalendarHttp http;

    @PostConstruct
    void init() {
        http = new OutboundCalendarHttp(OutboundHttpClient.create(guard));
    }

    @Produces
    @Dependent
    public CalendarHttp http() {
        return http;
    }

    @PreDestroy
    void close() {
        http.close();
    }
}
