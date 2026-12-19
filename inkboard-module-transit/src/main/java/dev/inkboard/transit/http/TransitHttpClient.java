package dev.inkboard.transit.http;

import dev.inkboard.transit.provider.TransitProviderException;

/**
 * The only way providers talk to the network. Production: {@link GuardedTransitHttpClient}; tests: a lambda that
 * returns recorded fixtures, so no test opens a socket.
 */
@FunctionalInterface
public interface TransitHttpClient {

    /**
     * Sends the request. Non-2xx statuses are returned, not thrown.
     *
     * @throws TransitProviderException {@code NETWORK}, {@code TOO_LARGE} or {@code URL_REJECTED}
     */
    HttpResponseData send(HttpRequestData request);
}
