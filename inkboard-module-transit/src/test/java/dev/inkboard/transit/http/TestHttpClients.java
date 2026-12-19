package dev.inkboard.transit.http;

import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.net.http.JdkOutboundTransport;
import dev.inkboard.spi.net.http.OutboundHttpClient;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;

/** The production HTTP client of the transit module, put together for tests (no DNS: IP literals only). */
public final class TestHttpClients {

    private TestHttpClients() {
    }

    /** Resolves IP literals locally; every name is unknown, so no test ever asks a DNS server. */
    public static final HostResolver LITERALS_ONLY = host -> {
        try {
            return List.of(InetAddress.ofLiteral(host));
        } catch (IllegalArgumentException e) {
            throw new UnknownHostException(host);
        }
    };

    /** The installation's guard with loopback allowed (the test switch), without DNS. */
    public static UrlGuard loopbackGuard() {
        return new UrlGuard(UrlGuardPolicy.DEFAULT.withLoopback(true), LITERALS_ONLY);
    }

    /** Production defaults (5 s connect, 10 s overall, 2 MiB) behind the loopback guard. */
    public static GuardedTransitHttpClient defaults() {
        return GuardedTransitHttpClient.create(loopbackGuard());
    }

    /** Other limits behind the loopback guard. */
    public static GuardedTransitHttpClient loopback(Duration connectTimeout, Duration overall, long maxBodyBytes) {
        return withGuard(loopbackGuard(), connectTimeout, overall, maxBodyBytes);
    }

    /** Other limits behind {@code guard}. */
    public static GuardedTransitHttpClient withGuard(UrlGuard guard, Duration connectTimeout, Duration overall,
            long maxBodyBytes) {
        return new GuardedTransitHttpClient(new OutboundHttpClient(guard, new JdkOutboundTransport(connectTimeout)),
                overall, maxBodyBytes);
    }
}
