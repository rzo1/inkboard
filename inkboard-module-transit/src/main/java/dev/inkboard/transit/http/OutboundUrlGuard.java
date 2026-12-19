package dev.inkboard.transit.http;

import dev.inkboard.transit.provider.TransitProviderException;

import java.net.URI;
import java.util.Locale;

/**
 * Syntax check of a configured provider base URL ({@code EfaConfig}, {@code OpenBoardsConfig}): absolute
 * {@code http}/{@code https} with a host and without user info. The SSRF guard itself (resolving the host, every
 * address allowed, every redirect hop) runs in the shared outbound client of the SPI before every request.
 */
@FunctionalInterface
public interface OutboundUrlGuard {

    /**
     * @throws TransitProviderException with kind {@code URL_REJECTED} if the URL must not be called
     */
    void check(URI uri);

    /** Accepts only absolute {@code http}/{@code https} URLs with a host and without user info. */
    static OutboundUrlGuard httpOnly() {
        return uri -> {
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                throw new TransitProviderException(TransitProviderException.Kind.URL_REJECTED,
                        "only http and https URLs are allowed, got scheme '" + scheme + "'");
            }
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                throw new TransitProviderException(TransitProviderException.Kind.URL_REJECTED,
                        "URL has no host");
            }
            if (uri.getRawUserInfo() != null) {
                throw new TransitProviderException(TransitProviderException.Kind.URL_REJECTED,
                        "URLs with user info are not allowed");
            }
        };
    }
}
