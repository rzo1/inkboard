package dev.inkboard.calendar.testsupport;

import dev.inkboard.calendar.http.OutboundCalendarHttp;
import dev.inkboard.spi.net.HostResolver;
import dev.inkboard.spi.net.UrlGuard;
import dev.inkboard.spi.net.UrlGuardPolicy;
import dev.inkboard.spi.net.http.JdkOutboundTransport;
import dev.inkboard.spi.net.http.OutboundHttpClient;
import dev.inkboard.spi.net.http.OutboundTransport;
import java.time.Duration;

/** The production HTTP stack of the calendar module, put together for tests. */
public final class CalendarHttps {

    private CalendarHttps() {
    }

    /** The module's HTTP on the shared client with {@code guard}, over a scripted transport (sees every hop). */
    public static OutboundCalendarHttp guarded(OutboundTransport transport, UrlGuard guard) {
        return new OutboundCalendarHttp(new OutboundHttpClient(guard, transport));
    }

    /** The real stack (JDK transport, default limits) with loopback allowed, for raw socket peers. */
    public static OutboundCalendarHttp loopback() {
        return new OutboundCalendarHttp(OutboundHttpClient.create(loopbackGuard()));
    }

    /** The real stack with loopback allowed and other limits. */
    public static OutboundCalendarHttp loopback(Duration timeout, long maxBodyBytes) {
        return new OutboundCalendarHttp(new OutboundHttpClient(loopbackGuard(),
                new JdkOutboundTransport(Duration.ofSeconds(2))), timeout, maxBodyBytes);
    }

    private static UrlGuard loopbackGuard() {
        return new UrlGuard(UrlGuardPolicy.DEFAULT.withLoopback(true), HostResolver.system());
    }
}
