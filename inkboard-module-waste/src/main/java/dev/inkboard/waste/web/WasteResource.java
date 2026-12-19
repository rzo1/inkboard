package dev.inkboard.waste.web;

import dev.inkboard.spi.render.WidgetPreviews;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.ApiResponses;
import dev.inkboard.spi.web.JsonOut;
import dev.inkboard.spi.web.JsonRequests;
import dev.inkboard.spi.web.PathIds;
import dev.inkboard.waste.config.ManualEntry;
import dev.inkboard.waste.config.TypeSetting;
import dev.inkboard.waste.config.WasteConfig;
import dev.inkboard.waste.config.WasteRules;
import dev.inkboard.waste.http.Credentials;
import dev.inkboard.waste.http.FeedUrls;
import dev.inkboard.waste.refresh.ConnectionTester;
import dev.inkboard.waste.refresh.WasteRefresher;
import dev.inkboard.waste.refresh.WasteSettings;
import dev.inkboard.waste.store.FetchState;
import dev.inkboard.waste.store.WasteStore;
import dev.inkboard.waste.subscription.Subscription;
import dev.inkboard.waste.subscription.SubscriptionInput;
import dev.inkboard.waste.subscription.SubscriptionService;
import dev.inkboard.waste.type.WasteClassifier;
import dev.inkboard.waste.type.WasteRule;
import dev.inkboard.waste.type.WasteType;
import dev.inkboard.waste.widget.UpcomingPickups;
import dev.inkboard.waste.widget.WasteData;
import dev.inkboard.waste.widget.WasteMessages;
import dev.inkboard.waste.widget.WasteNextWidget;
import dev.inkboard.waste.widget.WasteSource;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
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
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

/**
 * Admin API of the waste module (behind the core's admin session and CSRF check).
 *
 * <pre>
 * GET    /api/admin/waste/subscriptions              Subscription[] by name (with status and nextRefresh)
 * POST   /api/admin/waste/subscriptions              {name, url, username?, password?, enabled?, refreshHours?} -> 201
 * GET    /api/admin/waste/subscriptions/{id}         Subscription
 * PUT    /api/admin/waste/subscriptions/{id}         only the given properties -> Subscription
 * DELETE /api/admin/waste/subscriptions/{id}         204
 * POST   /api/admin/waste/subscriptions/{id}/refresh {result, subscription}; fetches now (bounded wait)
 * POST   /api/admin/waste/test                       {url, username?, password?, subscriptionId?} -> TestResult
 * GET    /api/admin/waste/rules                      {revision, rules: [{keyword, type}]}
 * PUT    /api/admin/waste/rules                      {revision, rules} -> RuleSet; 409 conflict with current
 * POST   /api/admin/waste/rules/reset                {revision} -> RuleSet (the defaults)
 * GET    /api/admin/waste/types                      [{id, name, shortName, customLabel?, hidden}]
 * PUT    /api/admin/waste/types/{id}                 {hidden?, label?} -> Type
 * GET    /api/admin/waste/entries                    ManualEntry[] by day
 * POST   /api/admin/waste/entries                    {date, type, note?} -> 201 ManualEntry
 * PUT    /api/admin/waste/entries/{id}               {date, type, note?} -> ManualEntry
 * DELETE /api/admin/waste/entries/{id}               204 (also when already gone)
 * GET    /api/admin/waste/upcoming?days=&amp;locale=     {timezone, today, days: [{date, relative, items}]}
 * GET    /api/admin/waste/preview.png?w&amp;h&amp;style&amp;targetId&amp;locale&amp;at   the widget, rendered like on the Kindle
 * GET    /api/admin/waste/settings                   {timezone}
 * PUT    /api/admin/waste/settings                   {timezone} -> {timezone}
 * </pre>
 * A subscription never contains its password, only {@code hasPassword}.
 */
@Path("/admin/waste")
public class WasteResource {

    static final int MAX_UPCOMING_DAYS = 366;

    @Inject
    private SubscriptionService subscriptions;

    @Inject
    private WasteStore store;

    @Inject
    private WasteRefresher refresher;

    @Inject
    private ConnectionTester tester;

    @Inject
    private WasteSettings settings;

    @Inject
    private WasteRules rules;

    @Inject
    private WasteConfig config;

    @Inject
    private WasteSource source;

    @Inject
    private WasteNextWidget widget;

    @Inject
    private WidgetPreviews previews;

    @Inject
    private Clock clock;

    // ---- subscriptions --------------------------------------------------------------------

    @GET
    @Path("/subscriptions")
    public Response list() {
        Map<Long, FetchState> states = store.subscriptions().stream()
                .collect(Collectors.toMap(view -> view.id(), view -> view.state()));
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (Subscription subscription : subscriptions.subscriptions()) {
            array.add(json(subscription, states.getOrDefault(subscription.id(), FetchState.NONE)));
        }
        return ApiResponses.json(200, array.build());
    }

    @POST
    @Path("/subscriptions")
    @Consumes("application/json")
    public Response create(byte[] body) {
        Subscription created = subscriptions.create(SubscriptionInput.merge(null, JsonRequests.object(body)));
        if (created.enabled()) {
            refresher.refreshSoon(created.id());
        }
        return ApiResponses.json(201, json(created, FetchState.NONE));
    }

    @GET
    @Path("/subscriptions/{id}")
    public Response get(@PathParam("id") String id) {
        Subscription subscription = subscriptions.subscription(PathIds.require(id, "Subscription"));
        return ApiResponses.json(200, json(subscription, store.state(subscription.id())));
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
            // the cached pickups belong to the old source; a running refresh of it stores nothing (revision)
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
        return ApiResponses.json(200, json(after, store.state(subscriptionId)));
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
        WasteRefresher.Result result = refresher.refreshNow(subscriptionId);
        JsonObjectBuilder json = Json.createObjectBuilder().add("result", result.name().toLowerCase(Locale.ROOT));
        subscriptions.find(subscriptionId)
                .ifPresent(subscription -> json.add("subscription", json(subscription, store.state(subscriptionId))));
        return ApiResponses.json(200, json.build());
    }

    /**
     * Tries a feed without saving it. With {@code subscriptionId} and without {@code password}, the stored password
     * of that subscription is used, but only for the same origin as its stored URL.
     */
    @POST
    @Path("/test")
    @Consumes("application/json")
    public Response test(byte[] body) {
        JsonObject json = JsonRequests.object(body);
        List<String> problems = new ArrayList<>();
        StringBuilder urlProblem = new StringBuilder();
        URI url = FeedUrls.parse(Inputs.string(json, "url", problems), urlProblem).orElse(null);
        if (url == null) {
            problems.add("url: " + urlProblem);
        }
        String username = Inputs.string(json, "username", problems);
        String password = Inputs.string(json, "password", problems);
        if (username != null && (username.strip().length() > SubscriptionInput.MAX_USERNAME
                || username.indexOf(':') >= 0 || username.chars().anyMatch(Character::isISOControl))) {
            problems.add("username: must have at most " + SubscriptionInput.MAX_USERNAME
                    + " characters, no ':' and no control characters");
        }
        if (password != null && (password.length() > SubscriptionInput.MAX_PASSWORD
                || password.chars().anyMatch(c -> c == '\r' || c == '\n'))) {
            problems.add("password: must have at most " + SubscriptionInput.MAX_PASSWORD
                    + " characters and no line breaks");
        }
        String storedId = Inputs.string(json, "subscriptionId", problems);
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        if ((password == null || password.isEmpty()) && storedId != null) {
            Subscription stored = subscriptions.subscription(PathIds.require(storedId, "Subscription"));
            if (FeedUrls.sameOrigin(stored.url(), url)) {
                password = stored.password();
            }
        }
        Credentials credentials = username == null || username.isBlank() ? null
                : new Credentials(username.strip(), password == null ? "" : password);
        ConnectionTester.TestResult result = tester.test(url, credentials);
        JsonObjectBuilder out = Json.createObjectBuilder()
                .add("ok", result.ok())
                .add("code", result.code())
                .add("eventCount", result.eventCount())
                .add("pickupCount", result.pickupCount())
                .add("problemCount", result.problemCount());
        JsonOut.put(out, "message", result.message());
        if (result.httpStatus() > 0) {
            out.add("httpStatus", result.httpStatus());
        } else {
            out.addNull("httpStatus");
        }
        if (!result.ok()) {
            out.add("codeText", WasteMessages.failure(result.code()).toJson());
        }
        JsonArrayBuilder list = Json.createArrayBuilder();
        result.problems().forEach(list::add);
        out.add("problems", list);
        JsonArrayBuilder next = Json.createArrayBuilder();
        for (ConnectionTester.SamplePickup pickup : result.next()) {
            JsonArrayBuilder types = Json.createArrayBuilder();
            pickup.types().forEach(type -> types.add(type.id()));
            next.add(Json.createObjectBuilder().add("date", pickup.date().toString()).add("summary", pickup.summary())
                    .add("types", types));
        }
        out.add("next", next);
        return ApiResponses.json(200, out.build());
    }

    // ---- rules ----------------------------------------------------------------------------

    @GET
    @Path("/rules")
    public Response getRules() {
        return ApiResponses.json(200, json(rules.current()));
    }

    @PUT
    @Path("/rules")
    @Consumes("application/json")
    public Response putRules(byte[] body) {
        JsonObject json = JsonRequests.object(body);
        List<String> problems = new ArrayList<>();
        Integer revision = Inputs.integer(json, "revision", 0, Integer.MAX_VALUE, problems);
        if (revision == null && problems.isEmpty()) {
            problems.add("revision: required");
        }
        List<WasteRule> list = new ArrayList<>();
        JsonValue value = json.get("rules");
        if (!(value instanceof JsonArray array)) {
            problems.add("rules: must be an array");
        } else if (array.size() > WasteRule.MAX_RULES) {
            problems.add("rules: at most " + WasteRule.MAX_RULES + " rules");
        } else {
            for (int i = 0; i < array.size(); i++) {
                rule(array.get(i), "rules[" + i + "]", problems).ifPresent(list::add);
            }
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        return replaceRules(revision, list);
    }

    @POST
    @Path("/rules/reset")
    @Consumes("application/json")
    public Response resetRules(byte[] body) {
        JsonObject json = JsonRequests.object(body);
        List<String> problems = new ArrayList<>();
        Integer revision = Inputs.integer(json, "revision", 0, Integer.MAX_VALUE, problems);
        if (revision == null) {
            throw ApiError.invalid(problems.isEmpty() ? List.of("revision: required") : problems);
        }
        return replaceRules(revision, WasteRule.DEFAULTS);
    }

    private Response replaceRules(int revision, List<WasteRule> list) {
        WasteRules.Replaced replaced = rules.replace(revision, list);
        if (!replaced.replaced()) {
            throw ApiError.conflict("The rules were changed meanwhile", json(replaced.current()));
        }
        return ApiResponses.json(200, json(replaced.current()));
    }

    private static java.util.Optional<WasteRule> rule(JsonValue value, String field, List<String> problems) {
        if (!(value instanceof JsonObject object)) {
            problems.add(field + ": must be an object {keyword, type}");
            return java.util.Optional.empty();
        }
        List<String> own = new ArrayList<>();
        String keyword = Inputs.singleLine(Inputs.string(object, "keyword", own), "keyword",
                WasteRule.MAX_KEYWORD_LENGTH, own);
        if (keyword != null && WasteClassifier.normalize(keyword).isBlank()) {
            own.add("keyword: needs at least one letter or digit");
        }
        WasteType type = WasteType.parse(Inputs.string(object, "type", own)).orElse(null);
        if (type == null || type == WasteType.OTHER) {
            own.add("type: must be one of " + ruleTypes());
        }
        own.forEach(problem -> problems.add(field + "." + problem));
        return own.isEmpty() ? java.util.Optional.of(new WasteRule(keyword, type)) : java.util.Optional.empty();
    }

    private static String ruleTypes() {
        return java.util.Arrays.stream(WasteType.values()).filter(type -> type != WasteType.OTHER)
                .map(WasteType::id).collect(Collectors.joining(", "));
    }

    private static JsonObject json(WasteRules.RuleSet set) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (WasteRule rule : set.rules()) {
            array.add(Json.createObjectBuilder().add("keyword", rule.keyword()).add("type", rule.type().id()));
        }
        return Json.createObjectBuilder().add("revision", set.revision()).add("rules", array).build();
    }

    // ---- types ----------------------------------------------------------------------------

    @GET
    @Path("/types")
    public Response getTypes() {
        JsonArrayBuilder array = Json.createArrayBuilder();
        config.typeSettings().values().stream().sorted(java.util.Comparator.comparing(TypeSetting::type))
                .forEach(setting -> array.add(json(setting)));
        return ApiResponses.json(200, array.build());
    }

    @PUT
    @Path("/types/{id}")
    @Consumes("application/json")
    public Response putType(@PathParam("id") String id, byte[] body) {
        WasteType type = WasteType.parse(id).orElseThrow(() -> ApiError.notFound("Waste type"));
        JsonObject json = JsonRequests.object(body);
        TypeSetting current = config.typeSettings().get(type);
        List<String> problems = new ArrayList<>();
        Boolean hidden = Inputs.bool(json, "hidden", problems);
        String label = current.label();
        if (json.containsKey("label")) {
            String value = Inputs.string(json, "label", problems);
            label = value == null || value.isBlank() ? null
                    : Inputs.singleLine(value, "label", WasteConfig.MAX_LABEL, problems);
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        TypeSetting updated = config.updateType(type, hidden == null ? current.hidden() : hidden, label);
        return ApiResponses.json(200, json(updated));
    }

    private static JsonObject json(TypeSetting setting) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", setting.type().id())
                .add("name", setting.type().label().toJson())
                .add("shortName", setting.type().shortLabelText().toJson())
                .add("hidden", setting.hidden());
        JsonOut.put(json, "customLabel", setting.label());
        return json.build();
    }

    // ---- manual entries -------------------------------------------------------------------

    @GET
    @Path("/entries")
    public Response entries() {
        JsonArrayBuilder array = Json.createArrayBuilder();
        config.entries().forEach(entry -> array.add(json(entry)));
        return ApiResponses.json(200, array.build());
    }

    @POST
    @Path("/entries")
    @Consumes("application/json")
    public Response createEntry(byte[] body) {
        EntryInput input = EntryInput.of(JsonRequests.object(body));
        return ApiResponses.json(201, json(config.createEntry(input.date(), input.type(), input.note())));
    }

    @PUT
    @Path("/entries/{id}")
    @Consumes("application/json")
    public Response updateEntry(@PathParam("id") String id, byte[] body) {
        long entryId = PathIds.require(id, "Entry");
        EntryInput input = EntryInput.of(JsonRequests.object(body));
        return ApiResponses.json(200, json(config.updateEntry(entryId, input.date(), input.type(), input.note())));
    }

    @DELETE
    @Path("/entries/{id}")
    public Response deleteEntry(@PathParam("id") String id) {
        config.deleteEntry(PathIds.require(id, "Entry"));
        return ApiResponses.noContent();
    }

    /** A validated manual entry. */
    record EntryInput(LocalDate date, WasteType type, String note) {

        static final LocalDate MIN = LocalDate.of(2000, 1, 1);
        static final LocalDate MAX = LocalDate.of(2199, 12, 31);

        static EntryInput of(JsonObject json) {
            List<String> problems = new ArrayList<>();
            LocalDate date = null;
            String text = Inputs.string(json, "date", problems);
            try {
                date = text == null ? null : LocalDate.parse(text);
            } catch (DateTimeParseException e) {
                date = null;
            }
            if (date == null || date.isBefore(MIN) || date.isAfter(MAX)) {
                problems.add("date: must be a date YYYY-MM-DD between 2000 and 2199");
            }
            WasteType type = WasteType.parse(Inputs.string(json, "type", problems)).orElse(null);
            if (type == null) {
                problems.add("type: must be a waste type id");
            }
            String note = null;
            String rawNote = Inputs.string(json, "note", problems);
            if (rawNote != null && !rawNote.isBlank()) {
                note = Inputs.singleLine(rawNote, "note", WasteConfig.MAX_NOTE, problems);
            }
            if (type == WasteType.OTHER && note == null && problems.isEmpty()) {
                problems.add("note: required for type other (it is the name shown)");
            }
            if (!problems.isEmpty()) {
                throw ApiError.invalid(problems);
            }
            return new EntryInput(date, type, note);
        }
    }

    private static JsonObject json(ManualEntry entry) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", Long.toString(entry.id()))
                .add("date", entry.date().toString())
                .add("type", entry.type().id());
        JsonOut.put(json, "note", entry.note());
        return json.build();
    }

    // ---- upcoming / preview ---------------------------------------------------------------

    /** The next pickup days as the widget sees them (rules applied, hidden types left out). */
    @GET
    @Path("/upcoming")
    public Response upcoming(@QueryParam("days") String days, @QueryParam("locale") String localeText) {
        int count = 30;
        if (days != null && !days.isBlank()) {
            try {
                count = Integer.parseInt(days.strip());
            } catch (NumberFormatException e) {
                count = -1;
            }
            if (count < 1 || count > MAX_UPCOMING_DAYS) {
                throw ApiError.invalid("days: must be between 1 and " + MAX_UPCOMING_DAYS);
            }
        }
        Locale locale = locale(localeText);
        ZoneId zone = settings.zone();
        LocalDate today = clock.instant().atZone(zone).toLocalDate();
        LocalDate last = today.plusDays(count - 1L);
        WasteData data = source.read(today, last);
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (UpcomingPickups.Day day : UpcomingPickups.days(data, today, last, java.util.Set.of(), locale)) {
            JsonArrayBuilder items = Json.createArrayBuilder();
            day.items().forEach(item -> items.add(Json.createObjectBuilder().add("type", item.type().id())
                    .add("label", item.label()).add("putOut", item.putOut())));
            array.add(Json.createObjectBuilder().add("date", day.date().toString())
                    .add("relative", WasteMessages.relativeDay(day.date(), today, locale)).add("items", items));
        }
        return ApiResponses.json(200, Json.createObjectBuilder().add("timezone", zone.getId())
                .add("today", today.toString()).add("days", array).build());
    }

    /** The widget rendered alone through the core's pipeline, as the Kindle would show it. */
    @GET
    @Path("/preview.png")
    public Response preview(@QueryParam("w") String w, @QueryParam("h") String h, @QueryParam("style") String style,
            @QueryParam("targetId") String targetId, @QueryParam("locale") String localeText,
            @QueryParam("at") String at) {
        List<String> problems = new ArrayList<>();
        int width = cells(w, 6, 12, "w", problems);
        int height = cells(h, 3, 24, "h", problems);
        if (style != null && !style.equals("large") && !style.equals("compact")) {
            problems.add("style: must be large or compact");
        }
        Instant instant = null;
        if (at != null && !at.isBlank()) {
            try {
                instant = Instant.parse(at.strip());
            } catch (DateTimeException e) {
                problems.add("at: must be an ISO instant such as 2026-12-19T18:00:00Z");
            }
        }
        if (targetId != null && (targetId.isBlank() || targetId.length() > 64)) {
            problems.add("targetId: invalid");
        }
        if (!problems.isEmpty()) {
            throw ApiError.invalid(problems);
        }
        JsonObject widgetConfig = Json.createObjectBuilder().add("style", style == null ? "large" : style).build();
        byte[] png;
        try {
            png = previews.widgetPng(widget, widgetConfig, width, height, targetId,
                    localeText == null ? null : locale(localeText), instant);
        } catch (NoSuchElementException e) {
            throw ApiError.notFound("Target");
        }
        return Response.ok(png, "image/png").header("Cache-Control", ApiResponses.NO_STORE).build();
    }

    private static int cells(String text, int fallback, int max, String field, List<String> problems) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        try {
            int value = Integer.parseInt(text.strip());
            if (value >= 1 && value <= max) {
                return value;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        problems.add(field + ": must be between 1 and " + max);
        return fallback;
    }

    private static Locale locale(String text) {
        return text != null && text.strip().toLowerCase(Locale.ROOT).startsWith("en") ? Locale.ENGLISH
                : Locale.GERMAN;
    }

    // ---- settings -------------------------------------------------------------------------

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
            List<String> problems = new ArrayList<>();
            ZoneId zone = WasteSettings.parse(Inputs.string(json, "timezone", problems))
                    .orElseThrow(() -> ApiError.invalid("timezone: must be a time zone id such as Europe/Berlin"));
            if (!zone.equals(settings.zone())) {
                settings.setZone(zone);
                refresher.reexpandAll();
            }
        }
        return getSettings();
    }

    // ---- helpers --------------------------------------------------------------------------

    private static JsonObject json(Subscription subscription, FetchState state) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("id", Long.toString(subscription.id()))
                .add("name", subscription.name())
                .add("url", subscription.url().toString())
                .add("hasPassword", subscription.password() != null && !subscription.password().isEmpty())
                .add("enabled", subscription.enabled())
                .add("refreshHours", subscription.refreshHours());
        JsonOut.put(json, "username", subscription.username());
        // when the scheduler fetches it next (an instant in the past: at the next tick); none while disabled
        JsonOut.put(json, "nextRefresh", subscription.enabled()
                ? WasteRefresher.nextAttempt(state, subscription.refreshHours()) : null);
        json.add("status", status(state));
        return json.build();
    }

    static JsonObject status(FetchState state) {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("failing", state.failing())
                .add("consecutiveFailures", state.consecutiveFailures())
                .add("eventCount", state.eventCount())
                .add("pickupCount", state.pickupCount())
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
            json.add("lastErrorText", WasteMessages.failure(state.lastErrorCode()).toJson());
        }
        JsonArrayBuilder problems = Json.createArrayBuilder();
        state.problems().forEach(problems::add);
        json.add("problems", problems);
        return json.build();
    }
}
