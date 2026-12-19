package dev.inkboard.transit.config;

import dev.inkboard.transit.http.TransitHttpClient;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.efa.EfaConfig;
import dev.inkboard.transit.provider.efa.EfaProvider;
import dev.inkboard.transit.provider.openboards.OpenBoardsConfig;
import dev.inkboard.transit.provider.openboards.OpenBoardsProvider;
import java.net.URI;
import java.util.Objects;

/**
 * A configured provider with its credentials in clear text (decrypted from the database; never returned by
 * the API, never logged: {@link #toString()} masks them).
 *
 * @param id           slug, e.g. {@code efa-bw}; also the cache and rate-limit key
 * @param apiKeyHeader EFA only: header name of the optional API key
 * @param apiKey       EFA: optional API key; OpenBoards: {@code DB-Api-Key}
 * @param clientId     OpenBoards: {@code DB-Client-ID}
 */
public record ProviderConfig(String id, String name, ProviderKind kind, URI baseUrl, String apiKeyHeader,
        String apiKey, String clientId, boolean enabled) {

    public ProviderConfig {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(baseUrl, "baseUrl");
    }

    /** The provider object for this configuration (plain Java, thread-safe). */
    public DepartureProvider create(TransitHttpClient http) {
        return switch (kind) {
            case EFA -> new EfaProvider(new EfaConfig(id, baseUrl, apiKeyHeader, apiKey, null,
                    EfaConfig.DEFAULT_REQUEST_LIMIT, null), http);
            case OPENBOARDS -> new OpenBoardsProvider(new OpenBoardsConfig(id, baseUrl, clientId, apiKey, null,
                    OpenBoardsConfig.DEFAULT_REQUEST_LIMIT), http);
        };
    }

    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isEmpty();
    }

    public boolean hasClientId() {
        return clientId != null && !clientId.isEmpty();
    }

    @Override
    public String toString() {
        return "ProviderConfig[id=" + id + ", kind=" + kind + ", baseUrl=" + baseUrl + ", apiKeyHeader=" + apiKeyHeader
                + ", apiKey=" + (hasApiKey() ? "***" : "none") + ", clientId=" + (hasClientId() ? "***" : "none")
                + ", enabled=" + enabled + "]";
    }
}
