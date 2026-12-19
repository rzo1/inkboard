package dev.inkboard.weather.http;

import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.net.http.JdkOutboundTransport;
import dev.inkboard.spi.net.http.OutboundHttpClient;
import java.time.Duration;

/** The production fetcher of the weather module with loopback allowed, for tests against raw loopback peers. */
public final class LoopbackFetchers {

    private LoopbackFetchers() {
    }

    /** The guard of the installation with loopback allowed (the test switch {@code inkboard.outbound.allow.loopback}). */
    public static UrlGuard guard() {
        return new UrlGuard(UrlGuardPolicy.DEFAULT.withLoopback(true), HostResolver.system());
    }

    /** Default deadline and size limit. */
    public static OutboundHttpFetcher create() {
        return new OutboundHttpFetcher(OutboundHttpClient.create(guard()));
    }

    /** Connect timeout, deadline of the whole exchange and size limit as given. */
    public static OutboundHttpFetcher create(Duration connectTimeout, Duration requestTimeout, long maxBodyBytes) {
        return new OutboundHttpFetcher(new OutboundHttpClient(guard(), new JdkOutboundTransport(connectTimeout)),
                requestTimeout, maxBodyBytes);
    }
}
