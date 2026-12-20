package dev.inkboard.core.target;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.render.CoreMessages;
import dev.inkboard.core.render.GridGeometry;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.web.ApiException;
import dev.inkboard.core.web.Responses;
import dev.inkboard.core.widget.BatteryWidget;
import dev.inkboard.core.widget.ClockWidget;
import dev.inkboard.core.widget.TextWidget;
import dev.inkboard.spi.util.Causes;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.JsonRequests;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Admin API of targets, their pages and layouts, and the previews; shapes of the frontend API
 * contract ({@code Target}, {@code Page}, {@code Layout}).
 *
 * <pre>
 * GET    /api/admin/targets                                   list
 * POST   /api/admin/targets                                   create ({name, ...}; "withDefaultPage": true adds a start page)
 * GET    /api/admin/targets/{id}
 * PUT    /api/admin/targets/{id}                              change (only the given properties; optional
 *                                                             {@code version}: 409 conflict + current if stale)
 * DELETE /api/admin/targets/{id}
 * POST   /api/admin/targets/{id}/token                        new access token; the old one stops working
 * GET    /api/admin/targets/{id}/pages                       Page[] in playlist order
 * POST   /api/admin/targets/{id}/pages                        create ({name, widgets?}) -> 201 Page
 * PUT    /api/admin/targets/{id}/pages/order                  {pageIds: [...]} -> Page[]
 * GET    /api/admin/targets/{id}/pages/{pageId}               Page
 * PATCH  /api/admin/targets/{id}/pages/{pageId}               {name?, enabled?} -> Page
 * DELETE /api/admin/targets/{id}/pages/{pageId}
 * GET    /api/admin/targets/{id}/pages/{pageId}/layout        Layout {pageId, version, columns, rows, grid, widgets}
 * PUT    /api/admin/targets/{id}/pages/{pageId}/layout        {version, widgets} -> Layout / 409 conflict + current
 * GET    /api/admin/targets/{id}/pages/{pageId}/preview.png   ?view=device|logical&amp;at=ISO: the saved page
 * POST   /api/admin/targets/{id}/pages/{pageId}/preview.png   {widgets}: an unsaved draft, same parameters
 * GET    /api/admin/targets/{id}/pages/{pageId}/widgets/{widgetId}/preview.png   ?at=ISO
 * POST   /api/admin/targets/{id}/widget-preview.png           {type, w?, h?, config?}: an unsaved widget, ?at=ISO
 * GET    /api/admin/targets/{id}/playlist                     {version, entries: [{pageId, enabled, validFrom, validUntil,
 *                                                              exclusive, expired, windows}]}
 * PUT    /api/admin/targets/{id}/playlist                     {version, entries} -> Playlist / 409 conflict + current
 * POST   /api/admin/targets/{id}/playlist/check               {at, entries?}: what the target shows at a wall time
 * GET    /api/admin/targets/{id}/battery-history              battery samples of the last 7 days
 * </pre>
 * Previews use the same renderer as the Kindle endpoint and do not count as a visit of the device.
 */
@Path("/admin/targets")
public class TargetResource {

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private dev.inkboard.spi.security.SecretCipher cipher;

    @Inject
    private WidgetValidator widgetValidator;

    @Inject
    private RenderService render;

    @Inject
    private Clock serverClock;

    @Inject
    private dev.inkboard.core.kindle.ScheduleGenerator schedules;

    // ---- targets -------------------------------------------------------------------------

    @GET
    public Response list() {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (TargetEntity target : targets.targets()) {
            array.add(json(target));
        }
        return Responses.json(array.build());
    }

    @POST
    @Consumes("application/json")
    public Response create(byte[] body) {
        JsonObject json = JsonRequests.object(body);
        TargetData data = TargetData.merge(TargetData.defaults(null), json);
        TargetEntity target = targets.createTarget(data, cipher.encrypt(kindle.newToken()));
        if (Boolean.TRUE.equals(JsonRequests.bool(json, "withDefaultPage"))) {
            Locale locale = TargetData.parseLocale(data.locale());
            GridGeometry grid = grid(target);
            targets.createPage(target.getId(), CoreMessages.get(locale, "page.default.name"),
                    defaultWidgets(grid, locale), grid);
        }
        return Responses.json(201, json(target).build());
    }

    @GET
    @Path("/{id}")
    public Response get(@PathParam("id") String id) {
        return Responses.json(json(targets.target(id)));
    }

    @PUT
    @Path("/{id}")
    @Consumes("application/json")
    public Response update(@PathParam("id") String id, byte[] body) {
        JsonObject json = JsonRequests.object(body);
        // optional optimistic lock: the settings version the client's form is based on (409 + current if stale)
        Integer version = JsonRequests.integer(json, "version");
        // merged with the committed target under its row lock (a concurrent change of other fields stays)
        TargetService.UpdatedTarget updated;
        try {
            updated = targets.updateTarget(id, version, current -> TargetData.merge(current, json));
        } catch (RuntimeException e) {
            ApiError api = Causes.find(e, ApiError.class).orElse(null);
            if (api != null && api.status() == 409 && api.current() == null && "conflict".equals(api.code())) {
                throw ApiError.conflict(api.getMessage(), json(targets.target(id)).build());
            }
            throw e;
        }
        jakarta.json.JsonArrayBuilder adjusted = jakarta.json.Json.createArrayBuilder();
        updated.adjustedPages().forEach(page -> adjusted.add(jakarta.json.Json.createObjectBuilder()
                .add("id", page.getId()).add("name", page.getName()).add("layoutVersion", page.getLayoutVersion())));
        // pages whose layout was moved into the new grid (restored or fitted), for the editor to reload
        return Responses.json(json(updated.target()).add("adjustedPages", adjusted));
    }

    @DELETE
    @Path("/{id}")
    public Response delete(@PathParam("id") String id) {
        targets.deleteTarget(id);
        return Responses.noContent();
    }

    @POST
    @Path("/{id}/token")
    public Response regenerateToken(@PathParam("id") String id) {
        return Responses.json(json(targets.replaceToken(id, cipher.encrypt(kindle.newToken()))));
    }

    // ---- pages ---------------------------------------------------------------------------

    @GET
    @Path("/{id}/pages")
    public Response pages(@PathParam("id") String id) {
        targets.target(id);
        return Responses.json(pageArray(id).build());
    }

    /** {@code {name, widgets?}}: appended at the end; without widgets the layout is empty. */
    @POST
    @Path("/{id}/pages")
    @Consumes("application/json")
    public Response createPage(@PathParam("id") String id, byte[] body) {
        JsonObject json = JsonRequests.object(body);
        TargetEntity target = targets.target(id);
        String name = pageName(JsonRequests.string(json, "name"), true);
        List<WidgetData> widgets = json.containsKey("widgets")
                ? widgetValidator.validate(json.get("widgets"), grid(target)) : null;
        // the widgets were validated against this grid: a rotation committed meanwhile is a 409
        PageEntity page = targets.createPage(id, name, widgets, widgets == null ? null : grid(target));
        return Responses.json(201, TargetJson.page(page, targets.widgets(page.getId()).size()).build());
    }

    @PUT
    @Path("/{id}/pages/order")
    @Consumes("application/json")
    public Response orderPages(@PathParam("id") String id, byte[] body) {
        JsonValue value = JsonRequests.object(body).get("pageIds");
        if (!(value instanceof JsonArray array)) {
            throw ApiException.invalid("pageIds: must be an array of page ids");
        }
        List<String> ids = new ArrayList<>();
        for (JsonValue element : array) {
            if (!(element instanceof JsonString text)) {
                throw ApiException.invalid("pageIds: must be an array of page ids");
            }
            ids.add(text.getString());
        }
        targets.orderPages(id, ids);
        return Responses.json(pageArray(id).build());
    }

    @GET
    @Path("/{id}/pages/{pageId}")
    public Response page(@PathParam("id") String id, @PathParam("pageId") String pageId) {
        PageEntity page = targets.page(id, pageId);
        return Responses.json(TargetJson.page(page, targets.widgets(pageId).size()));
    }

    /** {@code {name?, enabled?}}. */
    @PATCH
    @Path("/{id}/pages/{pageId}")
    @Consumes("application/json")
    public Response updatePage(@PathParam("id") String id, @PathParam("pageId") String pageId, byte[] body) {
        JsonObject json = JsonRequests.object(body);
        targets.target(id);
        String name = json.containsKey("name") ? pageName(JsonRequests.string(json, "name"), true) : null;
        Boolean enabled = JsonRequests.bool(json, "enabled");
        PageEntity page = targets.updatePage(id, pageId, name, enabled, null);
        return Responses.json(TargetJson.page(page, targets.widgets(pageId).size()));
    }

    @DELETE
    @Path("/{id}/pages/{pageId}")
    public Response deletePage(@PathParam("id") String id, @PathParam("pageId") String pageId) {
        targets.deletePage(id, pageId);
        return Responses.noContent();
    }

    // ---- layout --------------------------------------------------------------------------

    @GET
    @Path("/{id}/pages/{pageId}/layout")
    public Response layout(@PathParam("id") String id, @PathParam("pageId") String pageId) {
        return Responses.json(layoutJson(id, pageId));
    }

    /**
     * {@code {version, grid?: {cols, rows}, widgets: [...]}} replaces the whole widget list (with
     * {@code id}: update, without: create, missing: delete). 409 {@code conflict} with {@code current}
     * if the layout the editor holds is stale, whatever the widgets are (checked first: after a
     * rotation the stale editor's widgets may not fit the new grid, but its problem is the conflict):
     * {@code version} is not the current one, or {@code grid} (the grid the editor edited on) is not
     * the target's grid, or without {@code grid} the page's version was made on another grid
     * ({@link PageEntity#getLayoutGrid}); then 400 {@code validation_failed} with field paths such as
     * {@code widgets[2].config.size}.
     */
    @PUT
    @Path("/{id}/pages/{pageId}/layout")
    @Consumes("application/json")
    public Response saveLayout(@PathParam("id") String id, @PathParam("pageId") String pageId, byte[] body) {
        JsonObject json = JsonRequests.object(body);
        TargetEntity target = targets.target(id);
        PageEntity page = targets.page(id, pageId);
        Integer version = JsonRequests.integer(json, "version");
        if (version == null) {
            throw ApiException.invalid("version: required");
        }
        GridGeometry grid = grid(target);
        staleLayout(id, page, version, json, grid);
        if (!json.containsKey("widgets")) {
            throw ApiException.invalid("widgets: required");
        }
        List<WidgetData> widgets = widgetValidator.validate(json.get("widgets"), grid);
        try {
            targets.saveLayout(id, pageId, version, widgets, grid);
        } catch (RuntimeException e) {
            ApiError api = Causes.find(e, ApiError.class).orElse(null);
            if (api != null && api.status() == 409 && api.current() == null && "conflict".equals(api.code())) {
                throw ApiError.conflict(api.getMessage(), layoutJson(id, pageId).build());
            }
            throw e;
        }
        return Responses.json(layoutJson(id, pageId));
    }

    // ---- playlist ------------------------------------------------------------------------

    @GET
    @Path("/{id}/playlist")
    public Response playlist(@PathParam("id") String id) {
        TargetService.PlaylistState state = targets.playlist(id);
        return Responses.json(PlaylistJson.json(state.version(), state.entries(), today(id)));
    }

    /** The target's local date now (for {@code expired}). */
    private java.time.LocalDate today(String id) {
        return java.time.LocalDate.ofInstant(serverClock.instant(),
                TargetData.zoneOrDefault(targets.target(id).getTimezone()));
    }

    /**
     * {@code {version, entries}} replaces the whole playlist: order (= page order), enabled flags, date
     * ranges, exclusive flags and time windows (with refresh intervals). 409 {@code conflict} with {@code current} if {@code version} is not the current
     * one (also after any page was created, deleted, reordered, enabled or disabled meanwhile).
     */
    @PUT
    @Path("/{id}/playlist")
    @Consumes("application/json")
    public Response savePlaylist(@PathParam("id") String id, byte[] body) {
        targets.target(id);
        PlaylistJson.Input input = PlaylistJson.parse(JsonRequests.object(body), true);
        TargetService.PlaylistState saved;
        try {
            saved = targets.savePlaylist(id, input.version(), input.entries());
        } catch (RuntimeException e) {
            ApiError api = Causes.find(e, ApiError.class).orElse(null);
            if (api != null && api.status() == 409 && api.current() == null && "conflict".equals(api.code())) {
                TargetService.PlaylistState current = targets.playlist(id);
                throw ApiError.conflict(api.getMessage(),
                        PlaylistJson.json(current.version(), current.entries(), today(id)).build());
            }
            throw e;
        }
        return Responses.json(PlaylistJson.json(saved.version(), saved.entries(), today(id)));
    }

    /**
     * The "what shows when" check of the editor: which pages the target can show at a moment, with the
     * rules of the Kindle endpoint (local wall time of the target, P1 fallback, P2 DST).
     * {@code {at, entries?}}: {@code at} is a local wall time of the target ({@code 2026-12-07T07:30})
     * or an ISO instant/offset date-time; {@code entries} an unsaved playlist (default: the saved one).
     * A wall time inside a DST gap is checked at the first instant after the gap ({@code gap: true});
     * one inside the repeated hour is the same for both occurrences ({@code overlap: true}).
     */
    @POST
    @Path("/{id}/playlist/check")
    @Consumes("application/json")
    public Response checkPlaylist(@PathParam("id") String id, byte[] body) {
        TargetEntity target = targets.target(id);
        JsonObject json = JsonRequests.object(body);
        java.time.ZoneId zone = TargetData.zoneOrDefault(target.getTimezone());
        String at = JsonRequests.string(json, "at");
        Instant instant;
        boolean gap = false;
        boolean overlap = false;
        if (at == null || at.isBlank()) {
            instant = serverClock.instant();
        } else {
            java.time.LocalDateTime wall = localWallTime(at.strip());
            if (wall != null) {
                dev.inkboard.core.kindle.CheckTime time = dev.inkboard.core.kindle.CheckTime.ofWall(wall, zone);
                gap = time.gap();
                overlap = time.overlap();
                instant = time.instant();
            } else {
                try {
                    instant = clock(at).instant();
                } catch (ApiError e) {
                    throw ApiError.invalid("at: must be a local date-time (YYYY-MM-DDTHH:mm) of the target"
                            + " or an ISO 8601 date-time with offset");
                }
            }
        }
        List<dev.inkboard.core.kindle.Playlist.Entry> entries = json.containsKey("entries")
                && json.get("entries") != JsonValue.NULL
                ? PlaylistJson.parse(json, false).entries() : targets.entries(id);
        java.time.LocalDateTime local = java.time.LocalDateTime.ofInstant(instant, zone);
        dev.inkboard.core.kindle.Playlist.Eligibility result = dev.inkboard.core.kindle.Playlist.eligible(entries,
                local);
        JsonArrayBuilder pageIds = Json.createArrayBuilder();
        result.pageIds().forEach(pageIds::add);
        return Responses.json(Json.createObjectBuilder()
                .add("at", instant.atZone(zone).toOffsetDateTime().toString())
                .add("local", local.truncatedTo(java.time.temporal.ChronoUnit.MINUTES).toString())
                .add("weekday", local.getDayOfWeek().name().substring(0, 3))
                .add("timezone", zone.getId())
                .add("gap", gap)
                .add("overlap", overlap)
                .add("pageIds", pageIds)
                .add("fallback", result.fallback())
                .add("builtin", result.builtin())
                .add("exclusive", result.exclusive()));
    }

    /** {@code yyyy-MM-ddTHH:mm[:ss]} without offset, or {@code null} if {@code text} is not one. */
    private static java.time.LocalDateTime localWallTime(String text) {
        try {
            return java.time.LocalDateTime.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    // ---- previews ------------------------------------------------------------------------

    /**
     * The saved page; {@code view=device} (default) is byte-identical to the Kindle image for the
     * same clock, {@code view=logical} skips only the final rotation; {@code at} (ISO 8601) fixes the
     * render clock.
     */
    @GET
    @Path("/{id}/pages/{pageId}/preview.png")
    public Response pagePreview(@PathParam("id") String id, @PathParam("pageId") String pageId,
            @QueryParam("view") String view, @QueryParam("at") String at) {
        TargetEntity target = targets.target(id);
        targets.page(id, pageId);
        return Responses.png(render.pagePng(targets.widgets(pageId), render.context(target, clock(at)),
                TargetData.of(target).footer(), deviceView(view)));
    }

    /**
     * An unsaved draft of the page: {@code {version?, grid?, widgets: [...]}}, validated like a layout
     * save. With {@code version} and/or {@code grid} (what the draft is based on) a stale draft is 409
     * {@code conflict} with {@code current} before the widgets are validated, by the rules of a save:
     * after a rotation the draft may not fit the new grid, and the editor should say "changed
     * meanwhile", not "invalid". Without both the draft is only validated (as before).
     */
    @POST
    @Path("/{id}/pages/{pageId}/preview.png")
    @Consumes("application/json")
    public Response draftPreview(@PathParam("id") String id, @PathParam("pageId") String pageId,
            @QueryParam("view") String view, @QueryParam("at") String at, byte[] body) {
        TargetEntity target = targets.target(id);
        PageEntity page = targets.page(id, pageId);
        JsonObject json = JsonRequests.object(body);
        Integer version = JsonRequests.integer(json, "version");
        GridGeometry grid = grid(target);
        staleLayout(id, page, version, json, grid);
        List<WidgetData> widgets = widgetValidator.validate(
                json.containsKey("widgets") ? json.get("widgets") : JsonValue.EMPTY_JSON_ARRAY, grid);
        return Responses.png(render.pagePng(widgets, render.context(target, clock(at)),
                TargetData.of(target).footer(), deviceView(view)));
    }

    @GET
    @Path("/{id}/pages/{pageId}/widgets/{widgetId}/preview.png")
    public Response widgetPreview(@PathParam("id") String id, @PathParam("pageId") String pageId,
            @PathParam("widgetId") String widgetId, @QueryParam("at") String at) {
        TargetEntity target = targets.target(id);
        WidgetData widget = targets.widget(id, pageId, widgetId);
        return Responses.png(render.widgetPng(widget, render.context(target, clock(at)),
                TargetData.of(target).footer()));
    }

    @POST
    @Path("/{id}/widget-preview.png")
    @Consumes("application/json")
    public Response unsavedWidgetPreview(@PathParam("id") String id, @QueryParam("at") String at, byte[] body) {
        TargetEntity target = targets.target(id);
        List<String> problems = new ArrayList<>();
        WidgetData widget = widgetValidator.validate(JsonRequests.object(body), null, "widget", problems);
        if (!problems.isEmpty()) {
            throw new ApiException(400, "validation_failed", "The widget is not valid", problems);
        }
        return Responses.png(render.widgetPng(widget, render.context(target, clock(at)),
                TargetData.of(target).footer()));
    }

    /** {@code at} of a preview: ISO 8601 with offset ({@code 2026-12-06T08:15:00+01:00}) or an instant. */
    private Clock clock(String at) {
        if (at == null || at.isBlank()) {
            return serverClock;
        }
        try {
            return Clock.fixed(OffsetDateTime.parse(at.strip()).toInstant(), ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            try {
                return Clock.fixed(Instant.parse(at.strip()), ZoneOffset.UTC);
            } catch (DateTimeParseException again) {
                throw ApiError.invalid("at: must be an ISO 8601 date-time with offset");
            }
        }
    }

    private static boolean deviceView(String view) {
        if (view == null || view.isBlank() || "device".equals(view)) {
            return true;
        }
        if ("logical".equals(view)) {
            return false;
        }
        throw ApiException.invalid("view: must be logical or device");
    }

    // ---- telemetry -----------------------------------------------------------------------

    /** Battery samples of the last days, oldest first: {@code [{time, level, charging}]}. */
    @GET
    @Path("/{id}/battery-history")
    public Response batteryHistory(@PathParam("id") String id) {
        targets.target(id);
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (BatterySampleEntity sample : targets.batteryHistory(id)) {
            jakarta.json.JsonObjectBuilder json = Json.createObjectBuilder()
                    .add("time", java.time.Instant.ofEpochMilli(sample.getSampledMs()).toString())
                    .add("level", sample.getLevel());
            if (sample.getCharging() == null) {
                json.addNull("charging");
            } else {
                json.add("charging", sample.getCharging());
            }
            array.add(json);
        }
        return Responses.json(array.build());
    }

    // ---- helpers -------------------------------------------------------------------------

    private JsonArrayBuilder pageArray(String targetId) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (PageEntity page : targets.pages(targetId)) {
            array.add(TargetJson.page(page, targets.widgets(page.getId()).size()));
        }
        return array;
    }

    private jakarta.json.JsonObjectBuilder layoutJson(String targetId, String pageId) {
        TargetEntity target = targets.target(targetId);
        PageEntity page = targets.page(targetId, pageId);
        TargetData data = TargetData.of(target);
        return TargetJson.layout(page, RenderService.layout(data), data.footer(), targets.widgets(pageId));
    }

    private jakarta.json.JsonObjectBuilder json(TargetEntity target) {
        java.time.Instant expected = targets.expectedContact(target);
        jakarta.json.JsonObjectBuilder json = TargetJson.target(target, kindle.token(target).orElse(null),
                targets.pages(target.getId()).size(), targets.status(target)).add("refreshPlan", refreshPlan(target));
        // the same values as GET /api/admin/status, so the device detail of the web app needs no status call:
        // when the next request is expected (null if never seen) and the script version this server expects
        if (expected == null) {
            json.addNull("expectedNext");
        } else {
            json.add("expectedNext", expected.toString());
        }
        return json.add("scriptExpected", TelemetryPolicy.INKBOARD_SCRIPT_VERSION);
    }

    /**
     * What the device will do (M9 battery review): its schedule, the wake-ups per day of the coming week and the
     * battery estimate ({@code {schedule, wakesPerDay, awakeSecondsPerWake, batteryDays}}).
     */
    private jakarta.json.JsonObjectBuilder refreshPlan(TargetEntity target) {
        return dev.inkboard.core.kindle.BatteryEstimate.plan(schedules.schedule(target, serverClock.instant()),
                TargetData.zoneOrDefault(target.getTimezone()), serverClock.instant());
    }

    /**
     * 409 {@code conflict} with the current layout (incl. the target's grid) if what the editor holds is
     * stale: {@code version} is not the page's layout version, or the sent {@code grid} is not the
     * target's grid, or (no {@code grid} sent, {@code version} given) the page's layout version was
     * made on another grid than the current one (a rotation that did not move the page keeps its
     * version). {@code version} {@code null} and no {@code grid}: nothing to compare.
     */
    private void staleLayout(String targetId, PageEntity page, Integer version, JsonObject json,
            GridGeometry current) {
        String now = TargetService.gridKey(current);
        String sent = sentGrid(json);
        boolean stale = version != null && version != page.getLayoutVersion();
        if (sent != null) {
            stale |= !sent.equals(now);
        } else if (version != null && page.getLayoutGrid() != null) {
            stale |= !page.getLayoutGrid().equals(now);
        }
        if (stale) {
            throw ApiError.conflict("The layout was changed in the meantime",
                    layoutJson(targetId, page.getId()).build());
        }
    }

    /** The {@code grid {cols, rows}} of a layout request as {@code "<cols>x<rows>"}, {@code null} if absent. */
    private static String sentGrid(JsonObject json) {
        JsonValue value = json.get("grid");
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (!(value instanceof JsonObject grid)) {
            throw ApiException.invalid("grid: must be an object {cols, rows}");
        }
        Integer cols = JsonRequests.integer(grid, "cols");
        Integer rows = JsonRequests.integer(grid, "rows");
        if (cols == null || rows == null || cols < 1 || rows < 1) {
            throw ApiException.invalid("grid: cols and rows must be positive integers");
        }
        return LayoutMemory.key(cols, rows);
    }

    private static GridGeometry grid(TargetEntity target) {
        return RenderService.layout(TargetData.of(target)).grid();
    }

    private static String pageName(String name, boolean required) {
        if (name == null || name.isBlank()) {
            if (required) {
                throw new ApiException(400, "validation_failed", "The page is not valid", List.of("name: required"));
            }
            return null;
        }
        String stripped = name.strip();
        if (stripped.length() > TargetData.MAX_NAME_LENGTH || stripped.chars().anyMatch(Character::isISOControl)) {
            throw new ApiException(400, "validation_failed", "The page is not valid",
                    List.of("name: at most " + TargetData.MAX_NAME_LENGTH + " characters, no control characters"));
        }
        return stripped;
    }

    /** Start page of a new target: clock header, battery, a welcome note; only what fits on the grid. */
    private static List<WidgetData> defaultWidgets(GridGeometry grid, Locale locale) {
        String note = Json.createObjectBuilder()
                .add("text", CoreMessages.get(locale, "page.default.note")).build().toString();
        List<WidgetData> wanted = List.of(
                new WidgetData(null, ClockWidget.ID, 0, 0, 12, 3, "{}"),
                new WidgetData(null, TextWidget.ID, 0, 3, 12, 3, note),
                new WidgetData(null, BatteryWidget.ID, 0, grid.rows() - 1, 4, 1, "{}"));
        return wanted.stream().filter(widget -> grid.contains(widget.x(), widget.y(), widget.w(), widget.h()))
                .toList();
    }
}
