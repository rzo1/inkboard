package dev.inkboard.spi.net.http;

/**
 * One HTTP exchange without guard and without redirects; {@link OutboundHttpClient} puts the SSRF guard, the
 * redirect handling and the deadline of the whole fetch on top. Production: {@link JdkOutboundTransport}; tests may
 * plug in a scripted fake, so redirect and guard logic is testable without sockets.
 */
@FunctionalInterface
public interface OutboundTransport extends AutoCloseable {

    /**
     * Sends {@code request} to exactly {@code request.uri()} and returns the response, whatever its status. Must
     * return or fail by {@code deadlineNanos} ({@link System#nanoTime()} based), body included.
     *
     * @throws OutboundHttpException on timeouts, oversized bodies, network errors, interrupts and after close
     */
    OutboundResponse exchange(OutboundRequest request, long deadlineNanos) throws OutboundHttpException;

    /** Aborts running exchanges and refuses new ones; never waits. */
    @Override
    default void close() {
    }
}
