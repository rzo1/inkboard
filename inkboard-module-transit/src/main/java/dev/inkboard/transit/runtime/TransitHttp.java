package dev.inkboard.transit.runtime;

import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.transit.http.GuardedTransitHttpClient;
import dev.inkboard.transit.http.HttpRequestData;
import dev.inkboard.transit.http.HttpResponseData;
import dev.inkboard.transit.http.TransitHttpClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * The module's outbound HTTP: {@link GuardedTransitHttpClient} on the shared outbound client of the SPI (HTTP/1.1,
 * one 10 s deadline over the whole exchange including the guard's DNS lookup and the body, 2 MiB limit, no redirects,
 * neutral User-Agent) behind the shared SSRF guard of the core ({@link UrlGuard}, checked before every request
 * because base URLs are user-configured). The JVM-wide resolver guard checks the address the client really connects
 * to. On shutdown running exchanges are aborted, never awaited.
 */
@ApplicationScoped
public class TransitHttp implements TransitHttpClient {

    @Inject
    private UrlGuard urlGuard;

    private GuardedTransitHttpClient client;

    @PostConstruct
    void init() {
        client = GuardedTransitHttpClient.create(urlGuard);
    }

    @Override
    public HttpResponseData send(HttpRequestData request) {
        return client.send(request);
    }

    /** Aborts all running exchanges (idempotent, never waits). */
    @PreDestroy
    public void abort() {
        GuardedTransitHttpClient current = client;
        if (current != null) {
            current.close();
        }
    }
}
