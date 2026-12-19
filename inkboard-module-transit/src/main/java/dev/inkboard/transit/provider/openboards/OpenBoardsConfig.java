package dev.inkboard.transit.provider.openboards;

import dev.inkboard.transit.http.OutboundUrlGuard;

import java.net.URI;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Configuration of the DB OpenBoards provider (DB API Marketplace, product "OpenBoards", API version 1.0.3).
 *
 * @param providerId   id of this provider instance, e.g. {@code db-openboards}
 * @param baseUrl      API base URL, default {@link #DEFAULT_BASE_URL}
 * @param clientId     value of header {@code DB-Client-ID} (from the Marketplace application); a secret
 * @param apiKey       value of header {@code DB-Api-Key}; a secret
 * @param zone         zone for times without offset (the API documents offsets, this is a fallback)
 * @param requestLimit entries requested per call ({@code timeWindow.entryCount}), 1..50
 */
public record OpenBoardsConfig(String providerId, URI baseUrl, String clientId, String apiKey, ZoneId zone,
                               int requestLimit) {

    /** Server URL from the OpenAPI document published on the DB API Marketplace (checked 2026-12-06). */
    public static final URI DEFAULT_BASE_URL =
            URI.create("https://apis.deutschebahn.com/db-api-marketplace/apis/open-boards/v1");
    public static final int DEFAULT_REQUEST_LIMIT = 40;

    public OpenBoardsConfig {
        Objects.requireNonNull(providerId, "providerId");
        if (providerId.isBlank()) {
            throw new IllegalArgumentException("providerId must not be blank");
        }
        baseUrl = baseUrl == null ? DEFAULT_BASE_URL : URI.create(baseUrl.toString().replaceAll("/+$", ""));
        OutboundUrlGuard.httpOnly().check(baseUrl);
        clientId = clientId == null || clientId.isBlank() ? null : clientId.strip();
        apiKey = apiKey == null || apiKey.isBlank() ? null : apiKey.strip();
        zone = zone == null ? ZoneId.of("Europe/Berlin") : zone;
        if (requestLimit < 1 || requestLimit > 50) {
            throw new IllegalArgumentException("requestLimit must be 1..50");
        }
    }

    public static OpenBoardsConfig of(String providerId, String clientId, String apiKey) {
        return new OpenBoardsConfig(providerId, DEFAULT_BASE_URL, clientId, apiKey, null, DEFAULT_REQUEST_LIMIT);
    }

    public boolean hasCredentials() {
        return clientId != null && apiKey != null;
    }

    @Override
    public String toString() {
        return "OpenBoardsConfig[providerId=" + providerId + ", baseUrl=" + baseUrl + ", clientId="
                + (clientId == null ? "none" : "***") + ", apiKey=" + (apiKey == null ? "none" : "***")
                + ", zone=" + zone + ", requestLimit=" + requestLimit + "]";
    }
}
