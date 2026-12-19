package dev.inkboard.weather.service;

import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.net.http.OutboundHttpClient;
import dev.inkboard.weather.http.CacheValidators;
import dev.inkboard.weather.http.FetchException;
import dev.inkboard.weather.http.FetchResult;
import dev.inkboard.weather.http.HttpFetcher;
import dev.inkboard.weather.http.OutboundHttpFetcher;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.net.URI;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The one HTTP client of the weather module: {@link OutboundHttpFetcher} on the shared outbound client of the SPI
 * and the installation's SSRF guard narrowed to {@link UrlGuardPolicy#PUBLIC_ONLY} (keeping only its loopback switch,
 * which the tests' local DWD stub needs): the DWD sources are public servers, so neither the configured URL nor any
 * redirect hop may lead into the LAN, to a unique-local address or to a metadata address. The installation guard alone
 * does not prevent a redirect into the LAN: its policy allows private IPv4 for a LAN mailcow. Created once and closed only when the application stops ({@link #close()} aborts running exchanges of all
 * callers).
 */
@ApplicationScoped
public class WeatherHttp implements HttpFetcher {

    private static final System.Logger LOG = System.getLogger(WeatherHttp.class.getName());

    @Inject
    private UrlGuard guard;

    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile OutboundHttpFetcher fetcher;

    @PostConstruct
    void open() {
        fetcher = new OutboundHttpFetcher(OutboundHttpClient.create(publicOnly(guard)));
    }

    /** The installation guard narrowed to public addresses; its loopback switch (tests only) is kept. */
    static UrlGuard publicOnly(UrlGuard installation) {
        return installation.withPolicy(UrlGuardPolicy.PUBLIC_ONLY.withLoopback(installation.policy().allowLoopback()));
    }

    /** After {@link #close()} every fetch fails at once with "aborted: server stopping". */
    @Override
    public FetchResult fetch(URI uri, CacheValidators validators) throws FetchException {
        return fetcher.fetch(uri, validators);
    }

    /**
     * Aborts the exchanges that are running and refuses new ones. Called first by {@code WeatherScheduler.stop()}
     * (so a stalled DWD cannot hold up shutdown), and again by the container; idempotent.
     */
    @PreDestroy
    public void close() {
        if (closed.compareAndSet(false, true)) {
            LOG.log(System.Logger.Level.DEBUG, "Closing the weather HTTP client");
            fetcher.close();
        }
    }
}
