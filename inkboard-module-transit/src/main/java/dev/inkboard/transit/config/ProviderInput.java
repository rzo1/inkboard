package dev.inkboard.transit.config;

import dev.inkboard.spi.web.ApiError;
import dev.inkboard.transit.provider.Secrets;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The editable properties of a provider, validated; merged from the admin API's JSON into the current values.
 *
 * <p>JSON: {@code {name, kind: efa|openboards (create only), baseUrl?, apiKeyHeader?, apiKey?, clientId?,
 * enabled?}}. Secrets are never sent back; an absent {@code apiKey}/{@code clientId} keeps the stored value, a
 * string replaces it, {@code null} or {@code ""} removes it. A stored secret is never kept when the base URL
 * moves to another origin (scheme, host, port): it must be entered again, so it is never sent to a server the
 * admin did not enter it for.
 */
public record ProviderInput(String name, ProviderKind kind, URI baseUrl, String apiKeyHeader, SecretChange apiKey,
        String apiKeyValue, SecretChange clientId, String clientIdValue, boolean enabled) {

    public static final int MAX_SECRET = 1000;

    /** What an update does with a stored secret. */
    public enum SecretChange {
        KEEP, SET, CLEAR
    }

    /**
     * @param base current configuration or {@code null} (create)
     * @throws ApiError 400 with one detail per problem
     */
    public static ProviderInput merge(ProviderConfig base, JsonObject json) {
        List<String> problems = new ArrayList<>();
        String name = base == null ? null : base.name();
        if (base == null || json.containsKey("name")) {
            name = Inputs.text(Inputs.string(json, "name", problems), 100, "name", problems).orElse(name);
        }
        ProviderKind kind = base == null ? null : base.kind();
        if (base == null) {
            kind = ProviderKind.parse(Inputs.string(json, "kind", problems)).orElse(null);
            if (kind == null) {
                problems.add("kind: must be efa or openboards");
            }
        } else if (json.containsKey("kind") && !Objects.equals(Inputs.string(json, "kind", problems),
                base.kind().wireName())) {
            problems.add("kind: cannot be changed; create a new provider");
        }
        URI baseUrl = base == null ? null : base.baseUrl();
        if (json.containsKey("baseUrl") && json.get("baseUrl") != JsonValue.NULL) {
            baseUrl = Inputs.baseUrl(Inputs.string(json, "baseUrl", problems), "baseUrl", problems).orElse(baseUrl);
        } else if (baseUrl == null && kind != null) {
            baseUrl = kind.defaultBaseUrl();
        }
        String header = base == null ? null : base.apiKeyHeader();
        if (json.containsKey("apiKeyHeader")) {
            String value = Inputs.string(json, "apiKeyHeader", problems);
            header = value == null || value.isBlank() ? null : value.strip();
            if (header != null && !header.matches("[A-Za-z0-9-]{1,64}")) {
                problems.add("apiKeyHeader: letters, digits and '-' only, at most 64 characters");
            }
        }
        SecretChange apiKey = SecretChange.KEEP;
        String apiKeyValue = null;
        if (json.containsKey("apiKey")) {
            apiKeyValue = secret(json, "apiKey", problems);
            apiKey = apiKeyValue == null ? SecretChange.CLEAR : SecretChange.SET;
        }
        SecretChange clientId = SecretChange.KEEP;
        String clientIdValue = null;
        if (json.containsKey("clientId")) {
            clientIdValue = secret(json, "clientId", problems);
            clientId = clientIdValue == null ? SecretChange.CLEAR : SecretChange.SET;
        }
        boolean enabled = Inputs.bool(json, "enabled", base == null || base.enabled(), problems);

        if (base != null && baseUrl != null && !sameOrigin(base.baseUrl(), baseUrl)) {
            if (apiKey == SecretChange.KEEP && base.hasApiKey()) {
                problems.add("apiKey: enter the key again (the server of the base URL changed)");
            }
            if (clientId == SecretChange.KEEP && base.hasClientId()) {
                problems.add("clientId: enter the client id again (the server of the base URL changed)");
            }
        }
        if (kind == ProviderKind.EFA) {
            boolean hasKey = apiKey == SecretChange.SET || (apiKey == SecretChange.KEEP && base != null && base.hasApiKey());
            if (hasKey != (header != null)) {
                problems.add("apiKeyHeader: API key and header name must be set together");
            }
            if (clientId == SecretChange.SET) {
                problems.add("clientId: only for DB OpenBoards");
            }
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        return new ProviderInput(name, kind, baseUrl, kind == ProviderKind.EFA ? header : null, apiKey, apiKeyValue,
                clientId, clientIdValue, enabled);
    }

    private static String secret(JsonObject json, String key, List<String> problems) {
        String value = Inputs.string(json, key, problems);
        if (value == null || value.isBlank()) {
            return null;
        }
        String stripped = value.strip();
        if (stripped.length() > MAX_SECRET) {
            problems.add(key + ": must have at most " + MAX_SECRET + " characters");
            return null;
        }
        try {
            Secrets.requireValidHeaderValue(key, stripped);
        } catch (IllegalArgumentException e) {
            problems.add(e.getMessage().startsWith(key) ? key + ": " + e.getMessage().substring(key.length()).strip()
                    : key + ": " + e.getMessage());
            return null;
        }
        return stripped;
    }

    /** Same scheme, host and port (default ports made explicit). */
    static boolean sameOrigin(URI a, URI b) {
        return Optional.ofNullable(a.getScheme()).map(String::toLowerCase).equals(
                Optional.ofNullable(b.getScheme()).map(String::toLowerCase))
                && Optional.ofNullable(a.getHost()).map(String::toLowerCase).equals(
                        Optional.ofNullable(b.getHost()).map(String::toLowerCase))
                && port(a) == port(b);
    }

    private static int port(URI uri) {
        if (uri.getPort() > 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    @Override
    public String toString() {
        return "ProviderInput[name=" + name + ", kind=" + kind + ", baseUrl=" + baseUrl + ", apiKey=" + apiKey
                + ", clientId=" + clientId + ", enabled=" + enabled + "]";
    }
}
