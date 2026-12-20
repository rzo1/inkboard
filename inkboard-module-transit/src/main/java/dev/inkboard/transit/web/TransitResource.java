package dev.inkboard.transit.web;

import dev.inkboard.spi.net.ResolverGuard;
import dev.inkboard.spi.person.PersonRef;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.ApiResponses;
import dev.inkboard.spi.web.JsonOut;
import dev.inkboard.spi.web.JsonRequests;
import dev.inkboard.spi.web.PathIds;
import dev.inkboard.transit.cache.DepartureSnapshot;
import dev.inkboard.transit.commute.CommuteBoard;
import dev.inkboard.transit.commute.CommuteWindows;
import dev.inkboard.transit.commute.DisplayWindow;
import dev.inkboard.transit.commute.LeaveInfo;
import dev.inkboard.transit.config.CommuteInput;
import dev.inkboard.transit.config.CommuteRecord;
import dev.inkboard.transit.config.CommuteService;
import dev.inkboard.transit.config.ProviderConfig;
import dev.inkboard.transit.config.ProviderInput;
import dev.inkboard.transit.config.ProviderKind;
import dev.inkboard.transit.config.ProviderService;
import dev.inkboard.transit.model.Attribution;
import dev.inkboard.transit.model.Departure;
import dev.inkboard.transit.model.ProductClass;
import dev.inkboard.transit.model.Remark;
import dev.inkboard.transit.model.Stop;
import dev.inkboard.transit.provider.TransitProviderException;
import dev.inkboard.transit.runtime.ObservedProvider;
import dev.inkboard.transit.runtime.TransitRuntime;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * Admin API of the transit module (behind the core's admin session and CSRF check).
 *
 * <pre>
 * GET    /api/admin/transit/providers                 Provider[] (never the secrets: hasApiKey, hasClientId)
 * POST   /api/admin/transit/providers                 {name, kind: efa|openboards, baseUrl?, apiKeyHeader?, apiKey?,
 *                                                     clientId?, enabled?} -> 201 Provider
 * GET    /api/admin/transit/providers/{id}            Provider (with status: last fetch, last error)
 * PUT    /api/admin/transit/providers/{id}            only the given properties -> Provider
 * DELETE /api/admin/transit/providers/{id}            204; 409 in_use while a commute uses it
 * GET    /api/admin/transit/providers/{id}/stops?q=…  Stop[] (3..100 characters; rate limited -> 429, cached 10 min)
 * GET    /api/admin/transit/commutes?zone=…           Commute[] by name; zone (default Europe/Berlin) for active/next
 * POST   /api/admin/transit/commutes                  see {@link CommuteInput} -> 201 Commute
 * GET    /api/admin/transit/commutes/{id}?zone=…      Commute (zone as for the list; also on POST and PUT)
 * PUT    /api/admin/transit/commutes/{id}             {version, only the given properties} -> Commute; 409 conflict {current}
 * DELETE /api/admin/transit/commutes/{id}             204
 * POST   /api/admin/transit/commutes/{id}/preview     fetches now (bounded wait, rate limited) -> Preview
 * GET    /api/admin/transit/status                    {resolverGuard, zones, providers: [...]}
 * </pre>
 * Errors of a provider are answered as data ({@code error: {kind, message}}) for the preview, and as 429
 * {@code rate_limited} / 502 {@code provider_error} for the stop search; messages are the module's own short
 * texts, stack traces stay in the server log.
 */
@Path("/admin/transit")
public class TransitResource {

    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Europe/Berlin");

    @Inject
    private ProviderService providers;

    @Inject
    private CommuteService commutes;

    @Inject
    private TransitRuntime runtime;

    @Inject
    private Clock clock;

    // ---- providers --------------------------------------------------------------------------

    @GET
    @Path("/providers")
    public Response listProviders() {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (ProviderConfig config : providers.providers()) {
            array.add(json(config, runtime.providerStatus(config.id())));
        }
        return ApiResponses.json(200, array.build().toString());
    }

    @POST
    @Path("/providers")
    @Consumes("application/json")
    public Response createProvider(byte[] body) {
        ProviderConfig created = providers.create(ProviderInput.merge(null, JsonRequests.object(body)));
        runtime.providerChanged(created.id());
        return ApiResponses.json(201, json(created, runtime.providerStatus(created.id())).toString());
    }

    @GET
    @Path("/providers/{id}")
    public Response getProvider(@PathParam("id") String id) {
        ProviderConfig config = providers.provider(id);
        return ApiResponses.json(200, json(config, runtime.providerStatus(config.id())).toString());
    }

    @PUT
    @Path("/providers/{id}")
    @Consumes("application/json")
    public Response updateProvider(@PathParam("id") String id, byte[] body) {
        ProviderConfig base = providers.provider(id);
        ProviderConfig updated = providers.update(base.id(), ProviderInput.merge(base, JsonRequests.object(body)));
        runtime.providerChanged(updated.id());
        return ApiResponses.json(200, json(updated, runtime.providerStatus(updated.id())).toString());
    }

    @DELETE
    @Path("/providers/{id}")
    public Response deleteProvider(@PathParam("id") String id) {
        ProviderConfig base = providers.provider(id);
        providers.delete(base.id());
        runtime.providerChanged(base.id());
        return ApiResponses.noContent();
    }

    @GET
    @Path("/providers/{id}/stops")
    public Response stops(@PathParam("id") String id, @QueryParam("q") String query) {
        String q = query == null ? "" : query.strip();
        if (q.length() < 3 || q.length() > 100 || q.chars().anyMatch(c -> c < 0x20 || c == 0x7F)) {
            throw ApiError.invalid("q: 3 to 100 characters");
        }
        ProviderConfig config = providers.provider(id);
        if (config.kind() == ProviderKind.OPENBOARDS) {
            throw new ApiError(400, "not_supported", "This provider has no stop search; enter the stop id",
                    List.of());
        }
        List<Stop> stops;
        try {
            stops = runtime.searchStops(config.id(), q);
        } catch (TransitProviderException e) {
            throw providerError(e);
        }
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (Stop stop : stops) {
            JsonObjectBuilder json = Json.createObjectBuilder().add("id", stop.id()).add("name", stop.name());
            JsonOut.put(json, "place", stop.place());
            JsonArrayBuilder products = Json.createArrayBuilder();
            stop.products().stream().sorted().map(CommuteRecord::wireName).forEach(products::add);
            array.add(json.add("products", products));
        }
        return ApiResponses.json(200, array.build().toString());
    }

    // ---- commutes ---------------------------------------------------------------------------

    @GET
    @Path("/commutes")
    public Response listCommutes(@QueryParam("zone") String zone) {
        ZoneId z = zone(zone);
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (CommuteRecord commute : commutes.commutes()) {
            array.add(json(commute, z));
        }
        return ApiResponses.json(200, array.build().toString());
    }

    @POST
    @Path("/commutes")
    @Consumes("application/json")
    public Response createCommute(@QueryParam("zone") String zone, byte[] body) {
        ZoneId z = zone(zone);
        CommuteRecord created = commutes.create(CommuteInput.merge(null, JsonRequests.object(body)));
        return ApiResponses.json(201, json(created, z).toString());
    }

    @GET
    @Path("/commutes/{id}")
    public Response getCommute(@PathParam("id") String id, @QueryParam("zone") String zone) {
        ZoneId z = zone(zone);
        return ApiResponses.json(200, json(commutes.commute(PathIds.require(id, "Commute")), z).toString());
    }

    @PUT
    @Path("/commutes/{id}")
    @Consumes("application/json")
    public Response updateCommute(@PathParam("id") String id, @QueryParam("zone") String zone, byte[] body) {
        ZoneId z = zone(zone);
        long commuteId = PathIds.require(id, "Commute");
        CommuteRecord base = commutes.commute(commuteId);
        JsonObject input = JsonRequests.object(body);
        jakarta.json.JsonValue version = input.get("version");
        if (!(version instanceof jakarta.json.JsonNumber number) || !number.isIntegral()
                || number.bigDecimalValue().signum() < 0
                || number.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
            // exact range check: intValue() would wrap 2^32 + 1 around to 1
            throw ApiError.invalid("version: required, a whole number from 0 to " + Integer.MAX_VALUE);
        }
        CommuteRecord updated;
        try {
            updated = commutes.update(commuteId, number.intValue(), CommuteInput.merge(base, input));
        } catch (RuntimeException e) {
            for (Throwable cause : dev.inkboard.spi.util.Causes.chain(e)) {
                if (cause instanceof CommuteService.ConflictException conflict) {
                    throw ApiError.conflict(conflict.getMessage(), json(conflict.current(), z));
                }
            }
            throw e;
        }
        return ApiResponses.json(200, json(updated, z).toString());
    }

    @DELETE
    @Path("/commutes/{id}")
    public Response deleteCommute(@PathParam("id") String id) {
        commutes.delete(PathIds.require(id, "Commute"));
        return ApiResponses.noContent();
    }

    /**
     * Live preview: fetches the commute's stop now (ignores the cache TTL, still rate limited, waits at most
     * 15 s) and answers the board as the widget would show it, plus the unfiltered departures count.
     */
    @POST
    @Path("/commutes/{id}/preview")
    public Response preview(@PathParam("id") String id) {
        CommuteRecord commute = commutes.commute(PathIds.require(id, "Commute"));
        DepartureSnapshot snapshot = runtime.fetchNow(commute.providerId(), commute.stopId());
        Instant now = clock.instant();
        List<CommuteBoard.Row> rows = CommuteBoard.rows(commute.toCommute(), snapshot.departures(), now, false);
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("commuteId", Long.toString(commute.id()))
                .add("total", snapshot.departures().size())
                .add("stale", snapshot.stale());
        JsonOut.put(json, "fetchedAt", snapshot.fetchedAt());
        if (snapshot.error() != null) {
            json.add("error", Json.createObjectBuilder().add("kind", snapshot.error().kind().name())
                    .add("message", snapshot.error().getMessage() == null ? "" : snapshot.error().getMessage()));
        } else {
            json.addNull("error");
        }
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (CommuteBoard.Row row : rows) {
            array.add(json(row));
        }
        json.add("departures", array);
        runtime.provider(commute.providerId()).map(ObservedProvider::attribution)
                .ifPresentOrElse(a -> json.add("attribution", json(a)), () -> json.addNull("attribution"));
        return ApiResponses.json(200, json.build().toString());
    }

    // ---- status -----------------------------------------------------------------------------

    @GET
    @Path("/status")
    public Response status() {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (ProviderConfig config : providers.providers()) {
            array.add(json(config, runtime.providerStatus(config.id())));
        }
        JsonArrayBuilder zones = Json.createArrayBuilder();
        runtime.zones().stream().map(ZoneId::getId).sorted().forEach(zones::add);
        return ApiResponses.json(200, Json.createObjectBuilder()
                .add("resolverGuard", ResolverGuard.isActive())
                .add("zones", zones)
                .add("providers", array)
                .build().toString());
    }

    // ---- JSON -------------------------------------------------------------------------------

    private JsonObject json(ProviderConfig config, ObservedProvider.Status status) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", config.id())
                .add("name", config.name())
                .add("kind", config.kind().wireName())
                .add("baseUrl", config.baseUrl().toString())
                .add("hasApiKey", config.hasApiKey())
                .add("hasClientId", config.hasClientId())
                .add("enabled", config.enabled());
        JsonOut.put(json, "apiKeyHeader", config.apiKeyHeader());
        JsonObjectBuilder state = Json.createObjectBuilder()
                .add("failing", status.failing())
                .add("requests", status.requests());
        JsonOut.put(state, "lastAttempt", status.lastAttempt());
        JsonOut.put(state, "lastSuccess", status.lastSuccess());
        JsonOut.put(state, "lastFailure", status.lastFailure());
        JsonOut.put(state, "lastError", status.lastError());
        JsonOut.put(state, "lastErrorKind", status.lastErrorKind());
        // a failing provider pauses its background requests (exponential, at most 5 min, reset on success)
        runtime.backoff(config.id()).ifPresentOrElse(b -> state.add("backoff", Json.createObjectBuilder()
                .add("failures", b.failures()).add("until", b.until().toString())), () -> state.addNull("backoff"));
        return json.add("status", state).build();
    }

    private JsonObject json(CommuteRecord commute, ZoneId zone) {
        JsonArrayBuilder persons = Json.createArrayBuilder();
        commute.persons().stream().map(PersonRef::id).map(String::valueOf).forEach(persons::add);
        JsonArrayBuilder products = Json.createArrayBuilder();
        commute.products().stream().sorted().map(CommuteRecord::wireName).forEach(products::add);
        JsonArrayBuilder windows = Json.createArrayBuilder();
        for (DisplayWindow window : commute.windows()) {
            JsonArrayBuilder days = Json.createArrayBuilder();
            CommuteInput.dayCodes(window.days()).forEach(days::add);
            windows.add(Json.createObjectBuilder().add("days", days)
                    .add("start", CommuteInput.time(window.startMinute()))
                    .add("end", CommuteInput.time(window.endMinute())));
        }
        Instant now = clock.instant();
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", Long.toString(commute.id()))
                .add("name", commute.name())
                .add("personIds", persons)
                .add("providerId", commute.providerId())
                .add("stopId", commute.stopId())
                .add("stopName", commute.stopName())
                .add("destinations", strings(commute.destinations()))
                .add("via", strings(commute.via()))
                .add("lines", strings(commute.lines()))
                .add("products", products)
                .add("platforms", strings(commute.platforms()))
                .add("walkingMinutes", commute.walkingMinutes())
                .add("maxRows", commute.maxRows())
                .add("leadMinutes", commute.leadMinutes())
                .add("refreshMinutes", commute.refreshMinutes())
                .add("enabled", commute.enabled())
                .add("windows", windows)
                .add("version", commute.version())
                .add("active", CommuteWindows.isActive(commute.toCommute(), now, zone))
                .add("fetching", CommuteWindows.shouldFetch(commute.toCommute(), now, zone));
        Optional<String> next = CommuteWindows.nextWindowStart(commute.toCommute(), now, zone)
                .map(start -> start.toOffsetDateTime().toString());
        JsonOut.put(json, "nextWindowStart", next.orElse(null));
        return json.build();
    }

    private static JsonObject json(CommuteBoard.Row row) {
        Departure d = row.departure();
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("plannedTime", d.plannedTime().toString())
                .add("cancelled", d.cancelled())
                .add("realtime", d.realtime())
                .add("label", d.label())
                .add("product", CommuteRecord.wireName(d.product() == null ? ProductClass.OTHER : d.product()))
                .add("platformChanged", d.platformChanged())
                .add("leave", row.leave().status().name())
                .add("leaveMinutes", row.leave().minutes());
        JsonOut.put(json, "estimatedTime", d.estimatedTime());
        Integer delay = d.delayMinutes();
        if (delay == null) {
            json.addNull("delayMinutes");
        } else {
            json.add("delayMinutes", delay);
        }
        JsonOut.put(json, "destination", d.destination());
        JsonOut.put(json, "platform", d.platform());
        JsonOut.put(json, "plannedPlatform", d.plannedPlatform());
        JsonArrayBuilder remarks = Json.createArrayBuilder();
        for (Remark remark : d.remarks()) {
            remarks.add(String.valueOf(remark.text()));
        }
        json.add("remarks", remarks);
        if (row.leave().status() == LeaveInfo.Status.CANCELLED) {
            json.add("cancelledLeave", true);
        }
        return json.build();
    }

    private static JsonObject json(Attribution attribution) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("short", attribution.shortText())
                .add("source", attribution.source())
                .add("full", attribution.fullText())
                .add("license", attribution.licenseName());
        JsonOut.put(json, "licenseUrl", attribution.licenseUrl() == null ? null : attribution.licenseUrl().toString());
        return json.build();
    }

    private static JsonArrayBuilder strings(List<String> values) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        values.forEach(array::add);
        return array;
    }

    private static ApiError providerError(TransitProviderException e) {
        String message = e.getMessage() == null ? "provider error" : e.getMessage();
        return switch (e.kind()) {
            case RATE_LIMITED -> new ApiError(429, "rate_limited", message, List.of());
            case NOT_CONFIGURED -> new ApiError(409, "not_configured", message, List.of());
            case URL_REJECTED -> new ApiError(400, "url_rejected", message, List.of());
            default -> new ApiError(502, "provider_error", message, List.of());
        };
    }

    private static ZoneId zone(String text) {
        if (text == null || text.isBlank()) {
            return DEFAULT_ZONE;
        }
        try {
            return ZoneId.of(text);
        } catch (DateTimeException e) {
            throw ApiError.invalid("zone: unknown time zone");
        }
    }
}
