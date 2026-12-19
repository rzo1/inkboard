package dev.inkboard.weather.rest;

import dev.inkboard.spi.target.TargetDirectory;
import dev.inkboard.spi.target.TargetInfo;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.ApiResponses;
import dev.inkboard.spi.web.JsonOut;
import dev.inkboard.spi.web.JsonRequests;
import dev.inkboard.weather.dwd.DwdAttribution;
import dev.inkboard.weather.dwd.DwdEndpoints;
import dev.inkboard.weather.forecast.Forecast;
import dev.inkboard.weather.forecast.ForecastSnapshot;
import dev.inkboard.weather.forecast.RefreshPolicy;
import dev.inkboard.weather.service.ForecastService;
import dev.inkboard.weather.service.StationAssignments;
import dev.inkboard.weather.service.StationService;
import dev.inkboard.weather.service.WeatherScheduler;
import dev.inkboard.weather.station.GeoMath;
import dev.inkboard.weather.station.Station;
import dev.inkboard.weather.station.StationDistance;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import jakarta.json.JsonStructure;
import jakarta.json.JsonValue;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Admin API of the weather module ({@code /api/admin/weather}, protected by the core's admin session and CSRF
 * check like everything under {@code /api/admin}):
 * <ul>
 *   <li>{@code GET /admin/weather}: station catalog state, per target the station in use (override or nearest),
 *       per used station the forecast state (last successful fetch, last error).</li>
 *   <li>{@code GET /admin/weather/stations?q=&lat=&lon=&limit=}: station picker search; without {@code q} the
 *       stations nearest to {@code lat}/{@code lon}; with both, the hits carry their distance.</li>
 *   <li>{@code PUT /admin/weather/targets/{id}/station} {@code {"stationId": "K2689"}}: manual station.</li>
 *   <li>{@code DELETE /admin/weather/targets/{id}/station}: back to the nearest station.</li>
 *   <li>{@code POST /admin/weather/refresh}: refresh now, in the background (202).</li>
 * </ul>
 * Nothing here fetches on the request thread.
 */
@Path("/admin/weather")
@ApplicationScoped
public class WeatherResource {

    static final String JSON_TYPE = ApiResponses.JSON;
    static final int MAX_LIMIT = 50;
    private static final int MAX_BODY = 16 * 1024;
    private static final int MAX_QUERY = 100;

    @Inject
    private TargetDirectory targets;

    @Inject
    private StationService stations;

    @Inject
    private StationAssignments assignments;

    @Inject
    private ForecastService forecasts;

    @Inject
    private WeatherScheduler scheduler;

    @GET
    public Response overview() {
        StationService.CatalogState catalog = stations.state();
        JsonObjectBuilder catalogJson = Json.createObjectBuilder()
                .add("available", catalog.available())
                .add("stations", catalog.stations());
        JsonOut.put(catalogJson, "fetchedAt", catalog.fetchedAt());
        JsonOut.put(catalogJson, "lastAttempt", catalog.lastAttempt());
        JsonOut.put(catalogJson, "lastError", catalog.lastError());

        Map<String, Station> used = new LinkedHashMap<>();
        Map<String, List<String>> targetsOfStation = new LinkedHashMap<>();
        JsonArrayBuilder targetArray = Json.createArrayBuilder();
        for (TargetInfo target : targets.targets()) {
            StationAssignments.Assignment assignment = assignments.resolve(target.id(), target.latitude(),
                    target.longitude());
            targetArray.add(targetJson(target, assignment));
            if (assignment.station() != null) {
                used.putIfAbsent(assignment.station().id(), assignment.station());
                targetsOfStation.computeIfAbsent(assignment.station().id(), id -> new ArrayList<>()).add(target.id());
            }
        }
        JsonArrayBuilder stationArray = Json.createArrayBuilder();
        for (Station station : used.values()) {
            JsonArrayBuilder ids = Json.createArrayBuilder();
            targetsOfStation.get(station.id()).forEach(ids::add);
            stationArray.add(stationJson(station, null)
                    .add("sourceId", WeatherScheduler.SOURCE_PREFIX + station.id())
                    .add("targets", ids)
                    .add("forecast", snapshotJson(forecasts.snapshot(station))));
        }
        RefreshPolicy policy = forecasts.policy();
        return json(200, Json.createObjectBuilder()
                .add("catalog", catalogJson)
                .add("refreshIntervalMinutes", policy.refreshInterval().toMinutes())
                .add("staleAfterMinutes", policy.staleAfter().toMinutes())
                .add("attribution", Json.createObjectBuilder()
                        .add("de", DwdAttribution.GERMAN).add("en", DwdAttribution.ENGLISH))
                .add("targets", targetArray)
                .add("stations", stationArray)
                .build());
    }

    @GET
    @Path("/stations")
    public Response searchStations(@QueryParam("q") String query, @QueryParam("lat") String lat,
            @QueryParam("lon") String lon, @QueryParam("limit") String limitParam) {
        int limit = limit(limitParam);
        Double latitude = coordinate(lat, "lat", 90);
        Double longitude = coordinate(lon, "lon", 180);
        if ((latitude == null) != (longitude == null)) {
            throw error(400, "validation_failed", "lat and lon only together");
        }
        if (query != null && query.length() > MAX_QUERY) {
            throw error(400, "validation_failed", "q is longer than " + MAX_QUERY + " characters");
        }
        JsonArrayBuilder hits = Json.createArrayBuilder();
        if (query == null || query.isBlank()) {
            if (latitude != null) {
                for (StationDistance hit : stations.nearest(latitude, longitude, limit)) {
                    hits.add(stationJson(hit.station(), hit.distanceKm()));
                }
            }
        } else {
            for (Station station : stations.search(query, limit)) {
                Double distance = latitude == null ? null
                        : GeoMath.haversineKm(latitude, longitude, station.latitude(), station.longitude());
                hits.add(stationJson(station, distance));
            }
        }
        return json(200, Json.createObjectBuilder()
                .add("catalogAvailable", stations.catalog().isPresent())
                .add("stations", hits)
                .build());
    }

    @PUT
    @Path("/targets/{targetId}/station")
    @Consumes("application/json")
    public Response setStation(@PathParam("targetId") String targetId, byte[] body) {
        TargetInfo target = target(targetId);
        JsonObject json = object(body);
        JsonValue value = json.get("stationId");
        if (!(value instanceof JsonString string) || !DwdEndpoints.isValidStationId(string.getString())) {
            throw error(400, "validation_failed", "stationId: 4-5 letters or digits required");
        }
        if (stations.catalog().isEmpty()) {
            throw error(409, "catalog_missing", "The station catalog is not loaded yet; try again later");
        }
        Station station = stations.byId(string.getString())
                .orElseThrow(() -> error(400, "unknown_station", "No MOSMIX station with this id"));
        assignments.setOverride(target.id(), station);
        scheduler.requestRefresh();
        return json(200, targetJson(target, assignments.resolve(target.id(), target.latitude(), target.longitude()))
                .build());
    }

    @DELETE
    @Path("/targets/{targetId}/station")
    public Response clearStation(@PathParam("targetId") String targetId) {
        TargetInfo target = target(targetId);
        assignments.removeOverride(target.id());
        scheduler.requestRefresh();
        return json(200, targetJson(target, assignments.resolve(target.id(), target.latitude(), target.longitude()))
                .build());
    }

    @POST
    @Path("/refresh")
    public Response refresh() {
        scheduler.requestRefresh();
        return json(202, Json.createObjectBuilder().add("scheduled", true).build());
    }

    // ---- JSON ------------------------------------------------------------------------------

    static JsonObjectBuilder targetJson(TargetInfo target, StationAssignments.Assignment assignment) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("targetId", target.id())
                .add("name", target.name());
        JsonOut.put(json, "latitude", target.latitude());
        JsonOut.put(json, "longitude", target.longitude());
        json.add("source", assignment.source().name());
        if (assignment.station() == null) {
            json.addNull("station");
        } else {
            json.add("station", stationJson(assignment.station(), assignment.distanceKm()));
        }
        JsonOut.put(json, "problem", assignment.problem() == null ? null : assignment.problem().name());
        return json;
    }

    static JsonObjectBuilder stationJson(Station station, Double distanceKm) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", station.id())
                .add("name", station.name())
                .add("latitude", station.latitude())
                .add("longitude", station.longitude())
                .add("elevation", station.elevationMeters());
        if (distanceKm != null) {
            json.add("distanceKm", Math.round(distanceKm * 10) / 10.0);
        }
        return json;
    }

    static JsonObjectBuilder snapshotJson(ForecastSnapshot snapshot) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("status", snapshot.status().name())
                .add("refreshing", snapshot.refreshing());
        Optional<Forecast> forecast = snapshot.forecast();
        JsonOut.put(json, "fetchedAt", forecast.map(Forecast::fetchedAt).orElse(null));
        JsonOut.put(json, "issueTime", forecast.map(Forecast::issueTime).orElse(null));
        JsonOut.put(json, "validUntil", forecast.map(Forecast::validUntil).orElse(null));
        JsonOut.put(json, "lastAttempt", snapshot.lastAttempt());
        JsonOut.put(json, "lastError", snapshot.lastError());
        return json;
    }

    // ---- helpers ---------------------------------------------------------------------------

    private TargetInfo target(String targetId) {
        if (targetId == null || targetId.length() > 64) {
            throw error(404, "not_found", "Target not found");
        }
        return targets.target(targetId).orElseThrow(() -> error(404, "not_found", "Target not found"));
    }

    static JsonObject object(byte[] body) {
        try {
            return JsonRequests.object(body, MAX_BODY);
        } catch (ApiError e) {
            throw error(e.status(), e.code(), e.getMessage());
        }
    }

    static int limit(String value) {
        if (value == null || value.isBlank()) {
            return 20;
        }
        try {
            int parsed = Integer.parseInt(value.strip());
            if (parsed < 1 || parsed > MAX_LIMIT) {
                throw error(400, "validation_failed", "limit must be between 1 and " + MAX_LIMIT);
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw error(400, "validation_failed", "limit must be a number");
        }
    }

    static Double coordinate(String value, String name, double max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            double parsed = Double.parseDouble(value.strip());
            if (!(parsed >= -max && parsed <= max)) {
                throw error(400, "validation_failed", name + " must be between " + -max + " and " + max);
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw error(400, "validation_failed", name + " must be a number");
        }
    }

    /** A JSON error {@code {code, message}} (no field details), mapped as it is by the core. */
    static WebApplicationException error(int status, String code, String message) {
        return new WebApplicationException(message, ApiResponses.error(new ApiError(status, code, message)));
    }

    static Response json(int status, JsonStructure body) {
        return ApiResponses.json(status, body);
    }
}
