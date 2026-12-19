package dev.inkboard.waste.http;

import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.http.OutboundHttpClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;

/**
 * The HTTP stack of the waste module, one per application: the shared {@link OutboundHttpClient} of the SPI with the
 * installation's SSRF guard (the core's {@link UrlGuard}). The limits of a fetch are set per request by
 * {@link IcsFetcher}. Closed when the application stops, which aborts running fetches.
 */
@ApplicationScoped
public class WasteHttpProducer {

    @Inject
    private UrlGuard guard;

    private OutboundWasteHttp http;

    @PostConstruct
    void init() {
        http = new OutboundWasteHttp(OutboundHttpClient.create(guard));
    }

    @Produces
    @Dependent
    public WasteHttp http() {
        return http;
    }

    @PreDestroy
    void close() {
        http.close();
    }
}
