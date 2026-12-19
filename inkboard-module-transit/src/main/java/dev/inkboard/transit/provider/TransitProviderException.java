package dev.inkboard.transit.provider;

/**
 * Any failure of a departure provider. Unchecked, so it travels through caches and futures; callers that render
 * (widgets) never see it directly, they get a {@code DepartureSnapshot} with the error attached.
 * The message never contains credentials.
 */
public class TransitProviderException extends RuntimeException {

    public enum Kind {
        /** Connection failed, timeout, I/O error. */
        NETWORK,
        /** Unexpected HTTP status. */
        HTTP_STATUS,
        /** HTTP 401/403: missing or wrong credentials. */
        AUTH,
        /** Rejected by our own rate limiter or by the provider (HTTP 429). */
        RATE_LIMITED,
        /** Response could not be parsed. */
        PARSE,
        /** The provider answered with an error message. */
        PROVIDER_ERROR,
        /** The stop id is not known to the provider. */
        UNKNOWN_STOP,
        /** The response was larger than the configured limit. */
        TOO_LARGE,
        /** The URL was rejected (scheme, SSRF guard). */
        URL_REJECTED,
        /** The provider is not configured (e.g. missing credentials) or the operation is not supported. */
        NOT_CONFIGURED
    }

    private final Kind kind;
    private final boolean providerWide;

    public TransitProviderException(Kind kind, String message) {
        this(kind, message, (Throwable) null, false);
    }

    /**
     * @param providerWide the answer is not the provider's format at all (HTML maintenance page, proxy error page,
     *                     JSON without the provider's root): the provider as a whole is unusable right now, whatever
     *                     the kind says, so it backs off like an outage
     */
    public TransitProviderException(Kind kind, String message, Throwable cause, boolean providerWide) {
        super(message, cause);
        this.kind = kind;
        this.providerWide = providerWide;
    }

    public TransitProviderException(Kind kind, String message, Throwable cause) {
        this(kind, message, cause, false);
    }

    /** A failure of the provider as a whole, not of one stop (see the constructor). */
    public boolean providerWide() {
        return providerWide;
    }

    public Kind kind() {
        return kind;
    }

    @Override
    public String toString() {
        return "TransitProviderException[" + kind + "]: " + getMessage();
    }
}
