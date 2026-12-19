package dev.inkboard.calendar.web;

import dev.inkboard.calendar.cache.CalendarStore;
import dev.inkboard.calendar.cache.FetchState;
import dev.inkboard.calendar.http.Credentials;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.refresh.CalendarRefresher;
import dev.inkboard.calendar.refresh.CalendarSettings;
import dev.inkboard.calendar.refresh.ConnectionTester;
import dev.inkboard.calendar.subscription.Subscription;
import dev.inkboard.calendar.subscription.SubscriptionInput;
import dev.inkboard.calendar.subscription.SubscriptionKind;
import dev.inkboard.calendar.subscription.SubscriptionService;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.ApiResponses;
import dev.inkboard.spi.web.JsonOut;
import dev.inkboard.spi.web.JsonRequests;
import dev.inkboard.spi.web.PathIds;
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
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Admin API of the calendar module (behind the core's admin session and CSRF check).
 *
 * <pre>
 * GET    /api/admin/calendar/subscriptions              Subscription[] by name
 * POST   /api/admin/calendar/subscriptions              {name, kind, url, username?, password?, ownerPersonId?,
 *                                                        color?, grayTone?, enabled?, refreshMinutes?} -> 201
 * GET    /api/admin/calendar/subscriptions/{id}         Subscription
 * PUT    /api/admin/calendar/subscriptions/{id}         only the given properties -> Subscription
 * DELETE /api/admin/calendar/subscriptions/{id}         204
 * POST   /api/admin/calendar/subscriptions/{id}/refresh {result, subscription}; fetches now (bounded wait)
 * POST   /api/admin/calendar/test                       {kind, url, username?, password?, subscriptionId?}
 *                                                        -> {ok, code, message, httpStatus, eventCount, ...}
 * GET    /api/admin/calendar/events?from=YYYY-MM-DD&amp;days=1..31&amp;subscriptions=1,2   cached events
 * GET    /api/admin/calendar/settings                   {timezone}
 * PUT    /api/admin/calendar/settings                   {timezone} -> {timezone}
 * </pre>
 * A subscription never contains its password, only {@code hasPassword}.
 */
@Path("/admin/calendar")
public class CalendarResource {

    @Inject
    private SubscriptionService subscriptions;

    @Inject
    private CalendarStore store;

    @Inject
    private CalendarRefresher refresher;

    @Inject
    private ConnectionTester tester;

    @Inject
    private CalendarSettings settings;

    @Inject
    private Clock clock;

    @GET
    @Path("/subscriptions")
    public Response list() {
        Map<Long, FetchState> states = store.subscriptions().stream()
                .collect(Collectors.toMap(view -> view.id(), view -> view.state()));
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (Subscription subscription : subscriptions.subscriptions()) {
            array.add(json(subscription, states.getOrDefault(subscription.id(), FetchState.NONE)));
        }
        return ApiResponses.json(200, array.build().toString());
    }

    @POST
    @Path("/subscriptions")
    @Consumes("application/json")
    public Response create(byte[] body) {
        Subscription created = subscriptions.create(SubscriptionInput.merge(null, JsonRequests.object(body)));
        if (created.enabled()) {
            refresher.refreshSoon(created.id());
        }
        return ApiResponses.json(201, json(created, FetchState.NONE).toString());
    }

    @GET
    @Path("/subscriptions/{id}")
    public Response get(@PathParam("id") String id) {
        Subscription subscription = subscriptions.subscription(PathIds.require(id, "Subscription"));
        return ApiResponses.json(200, json(subscription, store.state(subscription.id())).toString());
    }

    @PUT
    @Path("/subscriptions/{id}")
    @Consumes("application/json")
    public Response update(@PathParam("id") String id, byte[] body) {
        long subscriptionId = PathIds.require(id, "Subscription");
        JsonObject json = JsonRequests.object(body);
        Subscription base = subscriptions.subscription(subscriptionId);
        SubscriptionService.Updated updated = subscriptions.update(subscriptionId, SubscriptionInput.merge(base, json));
        if (updated.fetchChanged()) {
            // the cached events belong to the old source; a running refresh of it stores nothing (revision)
            store.clearData(subscriptionId);
            refresher.forget(subscriptionId);
        }
        Subscription after = updated.subscription();
        if (!after.enabled()) {
            refresher.disabled(subscriptionId);
        }
        if (after.enabled() && (updated.fetchChanged() || !base.enabled())) {
            refresher.refreshSoon(subscriptionId);
        }
        return ApiResponses.json(200, json(after, store.state(subscriptionId)).toString());
    }

    @DELETE
    @Path("/subscriptions/{id}")
    public Response delete(@PathParam("id") String id) {
        long subscriptionId = PathIds.require(id, "Subscription");
        subscriptions.delete(subscriptionId);
        refresher.forget(subscriptionId);
        return ApiResponses.noContent();
    }

    @POST
    @Path("/subscriptions/{id}/refresh")
    public Response refresh(@PathParam("id") String id) {
        long subscriptionId = PathIds.require(id, "Subscription");
        subscriptions.subscription(subscriptionId);
        CalendarRefresher.Result result = refresher.refreshNow(subscriptionId);
        Optional<Subscription> after = subscriptions.find(subscriptionId);
        JsonObjectBuilder json = Json.createObjectBuilder().add("result", result.name().toLowerCase(Locale.ROOT));
        after.ifPresent(subscription -> json.add("subscription", json(subscription, store.state(subscriptionId))));
        return ApiResponses.json(200, json.build().toString());
    }

    /**
     * Tries a source without saving it. With {@code subscriptionId} and without {@code password}, the
     * stored password of that subscription is used, but only for the same origin (scheme, host, port)
     * as its stored URL, so a changed URL never receives the stored secret.
     */
    @POST
    @Path("/test")
    @Consumes("application/json")
    public Response test(byte[] body) {
        JsonObject json = JsonRequests.object(body);
        List<String> problems = new ArrayList<>();
        SubscriptionKind kind = SubscriptionKind.parse(JsonRequests.string(json, "kind")).orElse(null);
        if (kind == null) {
            problems.add("kind: must be caldav or ics");
        }
        JsonObject urlOnly = Json.createObjectBuilder()
                .add("name", "test").add("kind", kind == null ? "ics" : kind.wireName())
                .add("url", json.containsKey("url") ? json.get("url") : Json.createValue(""))
                .build();
        URI url = null;
        try {
            url = SubscriptionInput.merge(null, urlOnly).url();
        } catch (ApiError e) {
            problems.addAll(e.details());
        }
        String username = JsonRequests.string(json, "username");
        String password = JsonRequests.string(json, "password");
        if (username != null && (username.length() > SubscriptionInput.MAX_USERNAME || username.indexOf(':') >= 0)) {
            problems.add("username: must have at most " + SubscriptionInput.MAX_USERNAME
                    + " characters and must not contain ':'");
        }
        if (password != null && password.length() > SubscriptionInput.MAX_PASSWORD) {
            problems.add("password: must have at most " + SubscriptionInput.MAX_PASSWORD + " characters");
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        String storedId = JsonRequests.string(json, "subscriptionId");
        if (password == null && storedId != null) {
            Subscription stored = subscriptions.subscription(PathIds.require(storedId, "Subscription"));
            if (Subscription.sameOrigin(stored.url(), url)) {
                password = stored.password();
            }
        }
        Credentials credentials = username == null || username.isBlank() ? null
                : new Credentials(username.strip(), password == null ? "" : password);
        ConnectionTester.TestResult result = tester.test(kind, url, credentials);
        JsonObjectBuilder out = Json.createObjectBuilder()
                .add("ok", result.ok())
                .add("code", result.code())
                .add("eventCount", result.eventCount())
                .add("problemCount", result.problemCount());
        if (result.message() != null) {
            out.add("message", result.message());
        } else {
            out.addNull("message");
        }
        if (result.httpStatus() > 0) {
            out.add("httpStatus", result.httpStatus());
        } else {
            out.addNull("httpStatus");
        }
        JsonArrayBuilder list = Json.createArrayBuilder();
        result.problems().forEach(list::add);
        out.add("problems", list);
        return ApiResponses.json(200, out.build().toString());
    }

    @GET
    @Path("/events")
    public Response events(@QueryParam("from") String from, @QueryParam("days") String days,
            @QueryParam("subscriptions") String ids) {
        ZoneId zone = settings.zone();
        LocalDate first;
        try {
            first = from == null || from.isBlank() ? clock.instant().atZone(zone).toLocalDate() : LocalDate.parse(from);
        } catch (DateTimeParseException e) {
            throw ApiError.invalid("from: must be a date YYYY-MM-DD");
        }
        int count = 7;
        if (days != null && !days.isBlank()) {
            try {
                count = Integer.parseInt(days.strip());
            } catch (NumberFormatException e) {
                count = -1;
            }
            if (count < 1 || count > 31) {
                throw ApiError.invalid("days: must be between 1 and 31");
            }
        }
        List<Long> chosen = new ArrayList<>();
        if (ids == null || ids.isBlank()) {
            store.subscriptions().forEach(view -> chosen.add(view.id()));
        } else {
            for (String part : ids.split(",", 101)) {
                chosen.add(PathIds.require(part.strip(), "Subscription"));
            }
            if (chosen.size() > 100) {
                throw ApiError.invalid("subscriptions: at most 100 ids");
            }
        }
        Instant start = first.atStartOfDay(zone).toInstant();
        Instant end = first.plusDays(count).atStartOfDay(zone).toInstant();
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (CalendarEvent event : store.events(chosen, start, end, zone)) {
            if (event.lastDay(zone).isBefore(first) || !event.firstDay(zone).isBefore(first.plusDays(count))) {
                continue;
            }
            array.add(Json.createObjectBuilder()
                    .add("subscriptionId", event.calendarId())
                    .add("uid", event.uid())
                    .add("recurrenceId", event.recurrence().recurrenceId())
                    .add("title", event.title())
                    .add("location", event.location())
                    .add("allDay", event.allDay())
                    .add("start", event.allDay() ? event.startDate().toString() : event.start().toOffsetDateTime().toString())
                    .add("end", event.allDay() ? event.endDate().toString() : event.end().toOffsetDateTime().toString()));
        }
        return ApiResponses.json(200, Json.createObjectBuilder().add("timezone", zone.getId())
                .add("from", first.toString()).add("days", count).add("events", array).build());
    }

    @GET
    @Path("/settings")
    public Response getSettings() {
        return ApiResponses.json(200, Json.createObjectBuilder().add("timezone", settings.zone().getId()).build());
    }

    @PUT
    @Path("/settings")
    @Consumes("application/json")
    public Response putSettings(byte[] body) {
        JsonObject json = JsonRequests.object(body);
        if (json.containsKey("timezone")) {
            String text = JsonRequests.string(json, "timezone");
            ZoneId zone = CalendarSettings.parse(text)
                    .orElseThrow(() -> ApiError.invalid("timezone: must be a time zone id such as Europe/Berlin"));
            // the next refresh tick expands the stored documents for the new zone
            settings.setZone(zone);
        }
        return getSettings();
    }

    // ---- helpers --------------------------------------------------------------------------

    private static JsonObject json(Subscription subscription, FetchState state) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", Long.toString(subscription.id()))
                .add("name", subscription.name())
                .add("kind", subscription.kind().wireName())
                .add("url", subscription.url().toString())
                .add("hasPassword", subscription.password() != null && !subscription.password().isEmpty())
                .add("enabled", subscription.enabled())
                .add("refreshMinutes", subscription.refreshMinutes())
                .add("tone", subscription.effectiveTone());
        JsonOut.put(json, "username", subscription.username());
        JsonOut.put(json, "ownerPersonId", subscription.owner().isShared() ? null : Long.toString(subscription.owner().id()));
        JsonOut.put(json, "color", subscription.color());
        if (subscription.grayTone() == null) {
            json.addNull("grayTone");
        } else {
            json.add("grayTone", subscription.grayTone());
        }
        json.add("status", status(state));
        return json.build();
    }

    static JsonObject status(FetchState state) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("failing", state.failing())
                .add("consecutiveFailures", state.consecutiveFailures())
                .add("eventCount", state.eventCount())
                .add("problemCount", state.problemCount());
        JsonOut.put(json, "lastAttempt", state.lastAttempt());
        JsonOut.put(json, "lastSuccess", state.lastSuccess());
        JsonOut.put(json, "lastFailure", state.lastFailure());
        JsonOut.put(json, "dataFetchedAt", state.dataFetchedAt());
        JsonOut.put(json, "lastError", state.lastError());
        JsonOut.put(json, "lastErrorCode", state.lastErrorCode());
        if (state.lastErrorCode() == null) {
            json.addNull("lastErrorText");
        } else {
            json.add("lastErrorText", dev.inkboard.calendar.widget.CalendarMessages.failure(state.lastErrorCode()).toJson());
        }
        JsonArrayBuilder problems = Json.createArrayBuilder();
        state.problems().forEach(problems::add);
        json.add("problems", problems);
        return json.build();
    }
}
