package dev.inkboard.transit.provider.efa;

import dev.inkboard.transit.http.HttpRequestData;
import dev.inkboard.transit.http.HttpResponseData;
import dev.inkboard.transit.http.TransitHttpClient;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Departures;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.provider.Secrets;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;

/**
 * EFA (Mentz) rapidJSON provider: EFA-BW (default), VVS, or the official MobiData BW EFA-JSON-API
 * (other base URL plus optional API key header).
 *
 * <p>Requests (parameters as verified live on 2026-12-06 against {@code https://www.efa-bw.de/nvbw}):
 * <ul>
 *   <li>{@code XML_STOPFINDER_REQUEST?outputFormat=rapidJSON&type_sf=any&name_sf=…&SpEncId=0
 *       &coordOutputFormat=WGS84[dd.ddddd]}</li>
 *   <li>{@code XML_DM_REQUEST?outputFormat=rapidJSON&type_dm=stop&name_dm=<stop id>&mode=direct&useRealtime=1
 *       &limit=…&SpEncId=0&deleteAssignedStops_dm=1&useAllStops=1&coordOutputFormat=WGS84[dd.ddddd]
 *       &itdDate=yyyyMMdd&itdTime=HHmm&itdDateTimeDepArr=dep} (date and time in the instance's local zone)</li>
 * </ul>
 */
public final class EfaProvider implements DepartureProvider {

    private static final DateTimeFormatter ITD_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter ITD_TIME = DateTimeFormatter.ofPattern("HHmm");
    private static final int MAX_QUERY_LENGTH = 100;

    private final EfaConfig config;
    private final TransitHttpClient http;

    public EfaProvider(EfaConfig config, TransitHttpClient http) {
        this.config = Objects.requireNonNull(config, "config");
        this.http = Objects.requireNonNull(http, "http");
    }

    public EfaConfig config() {
        return config;
    }

    @Override
    public String id() {
        return config.providerId();
    }

    @Override
    public Attribution attribution() {
        return config.attribution();
    }

    @Override
    public List<Stop> searchStops(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String q = query.strip();
        if (q.length() > MAX_QUERY_LENGTH) {
            q = q.substring(0, MAX_QUERY_LENGTH);
        }
        return EfaResponseParser.parseStops(JsonValues.parseObject(get(stopFinderUri(q))));
    }

    @Override
    public List<Departure> departures(String stopId, Instant from, int limit, DepartureFilter filters) {
        if (stopId == null || stopId.isBlank()) {
            throw new IllegalArgumentException("stopId must not be blank");
        }
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        Objects.requireNonNull(from, "from");
        int requested = Math.max(limit, config.requestLimit());
        List<Departure> all = EfaResponseParser.parseDepartures(
                JsonValues.parseObject(get(departureMonitorUri(stopId.strip(), from, requested))), config.zone());
        return Departures.select(all, filters, limit);
    }

    URI stopFinderUri(String query) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("outputFormat", "rapidJSON");
        p.put("type_sf", "any");
        p.put("name_sf", query);
        p.put("SpEncId", "0");
        p.put("coordOutputFormat", "WGS84[dd.ddddd]");
        return uri("XML_STOPFINDER_REQUEST", p);
    }

    URI departureMonitorUri(String stopId, Instant from, int count) {
        ZonedDateTime local = from.atZone(config.zone());
        Map<String, String> p = new LinkedHashMap<>();
        p.put("outputFormat", "rapidJSON");
        p.put("type_dm", "stop");
        p.put("name_dm", stopId);
        p.put("mode", "direct");
        p.put("useRealtime", "1");
        p.put("limit", Integer.toString(count));
        p.put("SpEncId", "0");
        p.put("deleteAssignedStops_dm", "1");
        p.put("useAllStops", "1");
        p.put("coordOutputFormat", "WGS84[dd.ddddd]");
        p.put("itdDate", ITD_DATE.format(local));
        p.put("itdTime", ITD_TIME.format(local));
        p.put("itdDateTimeDepArr", "dep");
        return uri("XML_DM_REQUEST", p);
    }

    private URI uri(String endpoint, Map<String, String> params) {
        StringJoiner query = new StringJoiner("&");
        params.forEach((k, v) -> query.add(k + "=" + encode(v)));
        return URI.create(config.baseUrl() + "/" + endpoint + "?" + query);
    }

    /** Form encoding with {@code %20} for blanks; {@code :} stays readable (allowed in a query, used in ids). */
    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20").replace("%3A", ":");
    }

    private String get(URI uri) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", "application/json");
        Secrets.problem("EFA API key", config.apiKey()).ifPresent(p -> {
            throw new TransitProviderException(Kind.NOT_CONFIGURED, p);
        });
        if (config.apiKeyHeader() != null) {
            headers.put(config.apiKeyHeader(), config.apiKey());
        }
        HttpResponseData response = http.send(HttpRequestData.get(uri, headers));
        if (!response.isSuccess()) {
            throw statusError(response.status());
        }
        return response.bodyAsString();
    }

    static TransitProviderException statusError(int status) {
        return switch (status) {
            case 401, 403 -> new TransitProviderException(Kind.AUTH, "EFA rejected the request (HTTP " + status
                    + "); check the API key");
            case 429 -> new TransitProviderException(Kind.RATE_LIMITED, "EFA rate limit reached (HTTP 429)");
            default -> new TransitProviderException(Kind.HTTP_STATUS, "EFA answered HTTP " + status);
        };
    }
}
