package dev.inkboard.transit.provider.openboards;

import dev.inkboard.transit.http.HttpRequestData;
import dev.inkboard.transit.http.HttpResponseData;
import dev.inkboard.transit.http.TransitHttpClient;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.DepartureFilter;
import dev.inkboard.transit.model.Departures;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.Attributions;
import dev.inkboard.transit.provider.DepartureProvider;
import dev.inkboard.transit.provider.JsonValues;
import dev.inkboard.transit.provider.Secrets;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.provider.TransitProviderException.Kind;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.spi.JsonProvider;

import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * DB OpenBoards provider (optional, rail only). Implemented from the OpenAPI document of OpenBoards 1.0.3
 * (DB API Marketplace, checked 2026-12-06); <b>not verified against the live API</b>.
 *
 * <ul>
 *   <li>{@code POST {baseUrl}/departures}, JSON body {@code OpenDepartureBoardRequest}, answer
 *       {@code application/vnd.de.db.ris+json}; 404 is an RFC 7807 problem.</li>
 *   <li>Auth: headers {@code DB-Client-ID} and {@code DB-Api-Key}. Free plan: 10 requests per second.</li>
 *   <li>Stop ids: a DHID (e.g. {@code de:08125:1438}, the same id EFA uses) or a 7-digit EVA number.</li>
 *   <li>No stop search: OpenBoards has none (the separate OpenStation product would be needed).
 *       {@link #searchStops} therefore only echoes a well-formed DHID or EVA number; the UI should use the
 *       EFA stop search to find the DHID.</li>
 * </ul>
 */
public final class OpenBoardsProvider implements DepartureProvider {

    /** The schema documents no maximum; 15 covers regional lines without bloating the answer. */
    static final int MAX_VIA_STOPS = 15;
    static final String ACCEPT = "application/vnd.de.db.ris+json, application/problem+json, application/json";
    private static final Pattern DHID = Pattern.compile("^[a-z]{2}:\\d{5}:\\d+$");
    private static final Pattern EVA = Pattern.compile("^\\d{7}$");

    private final OpenBoardsConfig config;
    private final TransitHttpClient http;

    public OpenBoardsProvider(OpenBoardsConfig config, TransitHttpClient http) {
        this.config = Objects.requireNonNull(config, "config");
        this.http = Objects.requireNonNull(http, "http");
    }

    @Override
    public String id() {
        return config.providerId();
    }

    @Override
    public Attribution attribution() {
        return Attributions.DB_OPENBOARDS;
    }

    @Override
    public boolean supportsStopSearch() {
        return false;
    }

    /** Returns the stop id itself if the query is a DHID or EVA number, otherwise nothing (no search API). */
    @Override
    public List<Stop> searchStops(String query) {
        if (query == null) {
            return List.of();
        }
        String q = query.strip();
        if (DHID.matcher(q).matches() || EVA.matcher(q).matches()) {
            return List.of(new Stop(q, q, null, null, Set.of()));
        }
        return List.of();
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
        if (!config.hasCredentials()) {
            throw new TransitProviderException(Kind.NOT_CONFIGURED,
                    "DB OpenBoards needs a client id and an API key from the DB API Marketplace");
        }
        for (String problem : new String[]{
                Secrets.problem("DB client id", config.clientId()).orElse(null),
                Secrets.problem("DB API key", config.apiKey()).orElse(null)}) {
            if (problem != null) {
                throw new TransitProviderException(Kind.NOT_CONFIGURED, problem);
            }
        }
        int requested = Math.min(50, Math.max(limit, config.requestLimit()));
        String body = requestBody(stopId.strip(), from, requested);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Accept", ACCEPT);
        headers.put("DB-Client-ID", config.clientId());
        headers.put("DB-Api-Key", config.apiKey());
        HttpResponseData response = http.send(HttpRequestData.postJson(departuresUri(), headers, body));
        if (!response.isSuccess()) {
            throw statusError(response);
        }
        List<Departure> all = OpenBoardsParser.parseDepartures(JsonValues.parseObject(response.bodyAsString()),
                config.zone());
        return Departures.select(all, filters, limit);
    }

    URI departuresUri() {
        return URI.create(config.baseUrl() + "/departures");
    }

    /** {@code OpenDepartureBoardRequest} with stop, time window (start + entry count) and German texts. */
    static String requestBody(String stopId, Instant from, int entryCount) {
        JsonProvider json = JsonValues.provider();
        JsonObjectBuilder stop = json.createObjectBuilder();
        if (EVA.matcher(stopId).matches()) {
            stop.add("evaNumbers", json.createArrayBuilder().add(stopId));
        } else {
            stop.add("dhids", json.createArrayBuilder().add(stopId));
        }
        JsonObject request = json.createObjectBuilder()
                .add("stopPlaceOrStation", stop)
                .add("timeWindow", json.createObjectBuilder()
                        .add("timeStart", from.truncatedTo(ChronoUnit.SECONDS).toString())
                        .add("entryCount", entryCount))
                .add("maxEntriesPerTransportType", entryCount)
                // via stops feed the via filter ("towards Heilbronn" for a train to Osterburken); the default is 3
                .add("maxViaStops", MAX_VIA_STOPS)
                .add("languages", json.createArrayBuilder().add("deu"))
                .build();
        return request.toString();
    }

    private static TransitProviderException statusError(HttpResponseData response) {
        String problem = null;
        try {
            problem = OpenBoardsParser.problemText(JsonValues.parseObject(response.bodyAsString()));
        } catch (TransitProviderException ignored) {
            // body is not JSON
        }
        String suffix = problem == null ? "" : " (" + problem + ")";
        int status = response.status();
        return switch (status) {
            case 401, 403 -> new TransitProviderException(Kind.AUTH,
                    "DB OpenBoards rejected the credentials (HTTP " + status + ")" + suffix);
            case 404 -> new TransitProviderException(Kind.UNKNOWN_STOP, "DB OpenBoards: stop not found" + suffix);
            case 429 -> new TransitProviderException(Kind.RATE_LIMITED, "DB OpenBoards rate limit (HTTP 429)");
            default -> new TransitProviderException(Kind.HTTP_STATUS,
                    "DB OpenBoards answered HTTP " + status + suffix);
        };
    }
}
