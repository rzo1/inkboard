package dev.inkboard.transit.provider.efa;

import dev.inkboard.transit.http.OutboundUrlGuard;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.provider.Attributions;

import java.net.URI;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Configuration of one EFA (Mentz) rapidJSON instance.
 *
 * @param providerId    id of this provider instance, e.g. {@code efa-bw}
 * @param baseUrl       base URL without trailing slash, e.g. {@code https://www.efa-bw.de/nvbw}; the endpoints
 *                      {@code XML_STOPFINDER_REQUEST} and {@code XML_DM_REQUEST} are appended
 * @param apiKeyHeader  optional header name for an API key (official MobiData BW access); {@code null} if unused
 * @param apiKey        optional API key value (a secret: never logged, masked in {@link #toString()})
 * @param zone          time zone of the EFA instance, used for {@code itdDate}/{@code itdTime} and for times
 *                      without offset
 * @param requestLimit  number of departures requested per call (before client-side filtering), 1..100
 * @param attribution   attribution shown with the data
 */
public record EfaConfig(String providerId, URI baseUrl, String apiKeyHeader, String apiKey, ZoneId zone,
                        int requestLimit, Attribution attribution) {

    public static final URI EFA_BW_BASE_URL = URI.create("https://www.efa-bw.de/nvbw");
    public static final URI VVS_BASE_URL = URI.create("https://www3.vvs.de/mngvvs");
    public static final ZoneId DEFAULT_ZONE = ZoneId.of("Europe/Berlin");
    /** Enough for the board after filtering by platform or line on a busy stop. */
    public static final int DEFAULT_REQUEST_LIMIT = 40;

    public EfaConfig {
        Objects.requireNonNull(providerId, "providerId");
        if (providerId.isBlank()) {
            throw new IllegalArgumentException("providerId must not be blank");
        }
        baseUrl = normalize(Objects.requireNonNull(baseUrl, "baseUrl"));
        OutboundUrlGuard.httpOnly().check(baseUrl);
        if (baseUrl.getRawQuery() != null || baseUrl.getRawFragment() != null) {
            throw new IllegalArgumentException("base URL must not contain a query or fragment");
        }
        apiKeyHeader = blankToNull(apiKeyHeader);
        apiKey = blankToNull(apiKey);
        if ((apiKeyHeader == null) != (apiKey == null)) {
            throw new IllegalArgumentException("API key header and API key must be set together");
        }
        if (apiKeyHeader != null && !apiKeyHeader.matches("[A-Za-z0-9-]{1,64}")) {
            throw new IllegalArgumentException("invalid API key header name");
        }
        zone = zone == null ? DEFAULT_ZONE : zone;
        if (requestLimit < 1 || requestLimit > 100) {
            throw new IllegalArgumentException("requestLimit must be 1..100");
        }
        attribution = attribution == null ? Attributions.forEfaHost(baseUrl.getHost()) : attribution;
    }

    /** EFA-BW (NVBW) default instance, no key. */
    public static EfaConfig efaBw(String providerId) {
        return new EfaConfig(providerId, EFA_BW_BASE_URL, null, null, DEFAULT_ZONE, DEFAULT_REQUEST_LIMIT, null);
    }

    /** VVS instance, no key. */
    public static EfaConfig vvs(String providerId) {
        return new EfaConfig(providerId, VVS_BASE_URL, null, null, DEFAULT_ZONE, DEFAULT_REQUEST_LIMIT, null);
    }

    public EfaConfig withApiKey(String header, String key) {
        return new EfaConfig(providerId, baseUrl, header, key, zone, requestLimit, attribution);
    }

    private static URI normalize(URI uri) {
        String s = uri.toString();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return URI.create(s);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    @Override
    public String toString() {
        return "EfaConfig[providerId=" + providerId + ", baseUrl=" + baseUrl + ", apiKeyHeader=" + apiKeyHeader
                + ", apiKey=" + (apiKey == null ? "none" : "***") + ", zone=" + zone + ", requestLimit="
                + requestLimit + "]";
    }
}
