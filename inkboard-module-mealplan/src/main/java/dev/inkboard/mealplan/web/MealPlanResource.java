package dev.inkboard.mealplan.web;

import dev.inkboard.mealplan.domain.ConflictPolicy;
import dev.inkboard.mealplan.domain.CopyResult;
import dev.inkboard.mealplan.domain.IsoWeek;
import dev.inkboard.mealplan.domain.LocalizedName;
import dev.inkboard.mealplan.domain.MealEntry;
import dev.inkboard.mealplan.domain.MealPlanService;
import dev.inkboard.mealplan.domain.MealSlot;
import dev.inkboard.mealplan.domain.MealSlotNotFoundException;
import dev.inkboard.mealplan.domain.MealSlotService;
import dev.inkboard.mealplan.domain.MealWeeks;
import dev.inkboard.spi.web.ApiResponses;
import jakarta.inject.Inject;
import jakarta.json.JsonObject;
import jakarta.json.JsonStructure;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Admin/PWA API of the meal plan. Like every resource under {@code /api}, it needs a logged-in admin
 * and the CSRF header on mutating requests (core {@code AuthFilter}); the module does not check that
 * itself.
 *
 * <pre>
 * GET    /api/admin/mealplan/slots                     Slot[] (all, display order)
 * POST   /api/admin/mealplan/slots                     {id?, name: {de, en?}, active?} -> 201 Slot; 409 slot_exists
 * PUT    /api/admin/mealplan/slots/order               {ids: [...]} (every slot once) -> Slot[]
 * PATCH  /api/admin/mealplan/slots/{id}                {name?, active?} -> Slot
 * DELETE /api/admin/mealplan/slots/{id}                204; 409 slot_in_use (has entries: deactivate instead)
 * GET    /api/admin/mealplan/weeks/current?zone=Z      Week containing today in zone Z (default Europe/Berlin)
 * GET    /api/admin/mealplan/weeks/{2026-W50}?zone=Z   Week
 * POST   /api/admin/mealplan/weeks/{week}/copy         {from?: week (default: the week before), policy?:
 *                                                      fail|skip-existing|overwrite (default fail)} -> CopyResult;
 *                                                      409 conflict with current.conflicts (policy fail)
 * GET    /api/admin/mealplan/entries/{date}/{slotId}   Entry; 404
 * PUT    /api/admin/mealplan/entries/{date}/{slotId}   {text, notes?} -> Entry (create or replace); with the
 *                                                      header If-None-Match: * (or the query createOnly=true, for
 *                                                      clients that cannot set the header) create-only: 409
 *                                                      conflict with current = the entry another request saved
 *                                                      meanwhile
 * DELETE /api/admin/mealplan/entries/{date}/{slotId}   204; 404
 * GET    /api/admin/mealplan/suggestions?q=&amp;limit=     Suggestion[] {text, count, lastUsed} from past meals
 * </pre>
 *
 * Shapes: see {@link MealJson}. Errors: {@code {code, message, fields?, current?}}. The resource has no
 * transaction of its own: every service call is one transaction, and exceptions are mapped after the
 * transaction has ended ({@link MealPlanExceptionMappers}).
 */
@Path("/admin/mealplan")
public class MealPlanResource {

    private static final Pattern ZONE = Pattern.compile("[A-Za-z]+(/[A-Za-z0-9_+-]+)+|UTC");
    static final int DEFAULT_SUGGESTIONS = 8;
    static final int MAX_QUERY_LENGTH = 200;

    @Inject
    private MealPlanService plan;

    @Inject
    private MealSlotService slots;

    @Inject
    private Clock clock;

    // ---- slots -------------------------------------------------------------------------------

    @GET
    @Path("/slots")
    public Response listSlots() {
        return json(200, MealJson.slots(slots.all()));
    }

    @POST
    @Path("/slots")
    @Consumes("application/json")
    public Response createSlot(byte[] body) {
        JsonObject json = MealJson.object(body);
        LocalizedName name = MealJson.name(json, "name");
        if (name == null) {
            throw MealPlanApiException.invalid("name", "required");
        }
        String id = MealJson.string(json, "id");
        if (id != null && !MealSlot.isValidId(id)) {
            throw MealPlanApiException.invalid("id", "must match [a-z][a-z0-9_-]{0,31}");
        }
        Boolean active = MealJson.bool(json, "active");
        MealSlot created = validated("id", () -> slots.create(id, name, active == null || active));
        return json(201, MealJson.slot(created));
    }

    @PUT
    @Path("/slots/order")
    @Consumes("application/json")
    public Response reorderSlots(byte[] body) {
        List<String> ids = MealJson.strings(MealJson.object(body), "ids");
        if (ids == null) {
            throw MealPlanApiException.invalid("ids", "required");
        }
        return json(200, MealJson.slots(validated("ids", () -> slots.reorder(ids))));
    }

    @PATCH
    @Path("/slots/{id}")
    @Consumes("application/json")
    public Response updateSlot(@PathParam("id") String id, byte[] body) {
        JsonObject json = MealJson.object(body);
        LocalizedName name = MealJson.name(json, "name");
        Boolean active = MealJson.bool(json, "active");
        return json(200, MealJson.slot(slots.update(requireSlotId(id), name, active)));
    }

    @DELETE
    @Path("/slots/{id}")
    public Response deleteSlot(@PathParam("id") String id) {
        if (!slots.delete(requireSlotId(id))) {
            throw new MealSlotNotFoundException(id);
        }
        return noContent();
    }

    // ---- weeks -------------------------------------------------------------------------------

    @GET
    @Path("/weeks/current")
    public Response currentWeek(@QueryParam("zone") String zone) {
        LocalDate today = MealWeeks.today(clock.instant(), zone(zone));
        return json(200, MealJson.week(plan.week(IsoWeek.of(today)), today));
    }

    @GET
    @Path("/weeks/{week}")
    public Response week(@PathParam("week") String week, @QueryParam("zone") String zone) {
        LocalDate today = MealWeeks.today(clock.instant(), zone(zone));
        return json(200, MealJson.week(plan.week(isoWeek("week", week)), today));
    }

    @POST
    @Path("/weeks/{week}/copy")
    @Consumes("application/json")
    public Response copyWeek(@PathParam("week") String week, byte[] body) {
        IsoWeek target = isoWeek("week", week);
        JsonObject json = body == null || body.length == 0 ? JsonObject.EMPTY_JSON_OBJECT : MealJson.object(body);
        String from = MealJson.string(json, "from");
        IsoWeek source = from == null ? previous(target) : isoWeek("from", from);
        ConflictPolicy policy = policy(MealJson.string(json, "policy"));
        if (source.equals(target)) {
            throw MealPlanApiException.invalid("from", "must differ from the target week");
        }
        // CopyConflictException passes through: the transaction of copyWeek rolls back, then it is mapped to 409
        CopyResult result = plan.copyWeek(source, target, policy);
        return json(200, MealJson.copyResult(result));
    }

    // ---- entries -----------------------------------------------------------------------------

    @GET
    @Path("/entries/{date}/{slotId}")
    public Response getEntry(@PathParam("date") String date, @PathParam("slotId") String slotId) {
        LocalDate day = date("date", date);
        if (!MealSlot.isValidId(slotId)) {
            throw MealPlanApiException.notFound("Meal entry");
        }
        return plan.find(day, slotId).map(entry -> json(200, MealJson.entry(entry)))
                .orElseThrow(() -> MealPlanApiException.notFound("Meal entry"));
    }

    @PUT
    @Path("/entries/{date}/{slotId}")
    @Consumes("application/json")
    public Response saveEntry(@PathParam("date") String date, @PathParam("slotId") String slotId,
            @HeaderParam("If-None-Match") String ifNoneMatch, @QueryParam("createOnly") String createOnlyParam,
            byte[] body) {
        boolean createOnly = (ifNoneMatch != null && ifNoneMatch.trim().equals("*")) || createOnly(createOnlyParam);
        LocalDate day = date("date", date);
        if (!MealSlot.isValidId(slotId)) {
            throw MealPlanApiException.invalid("slotId", "invalid");
        }
        JsonObject json = MealJson.object(body);
        String text = MealJson.string(json, "text");
        String notes = MealJson.string(json, "notes");
        if (text == null) {
            throw MealPlanApiException.invalid("text", "required");
        }
        try {
            new MealEntry(day, slotId, text, null);
        } catch (IllegalArgumentException e) {
            throw MealPlanApiException.invalid("text", e.getMessage());
        }
        try {
            new MealEntry(day, slotId, "-", notes);
        } catch (IllegalArgumentException e) {
            throw MealPlanApiException.invalid("notes", e.getMessage());
        }
        MealEntry saved;
        try {
            if (createOnly) {
                Optional<MealEntry> existing = plan.create(day, slotId, text, notes);
                if (existing.isPresent()) {
                    throw new MealPlanApiException(409, "conflict", "The meal was saved meanwhile by someone else",
                            Map.of(), MealJson.entry(existing.get()));
                }
                saved = new MealEntry(day, slotId, text, notes);
            } else {
                saved = plan.save(day, slotId, text, notes);
            }
        } catch (MealSlotNotFoundException e) {
            throw MealPlanApiException.invalid("slotId", "unknown");
        } catch (IllegalArgumentException e) {
            // the only remaining reason: the slot is inactive
            throw MealPlanApiException.invalid("slotId", "inactive");
        }
        return json(200, MealJson.entry(saved));
    }

    /** {@link #saveEntry(String, String, String, String, byte[])} with only the header precondition. */
    public Response saveEntry(String date, String slotId, String ifNoneMatch, byte[] body) {
        return saveEntry(date, slotId, ifNoneMatch, null, body);
    }

    /** {@link #saveEntry(String, String, String, String, byte[])} without a precondition (create or replace). */
    public Response saveEntry(String date, String slotId, byte[] body) {
        return saveEntry(date, slotId, null, null, body);
    }

    /** The query flag {@code createOnly}: absent or {@code false} = off, {@code true} = on, anything else 400. */
    static boolean createOnly(String value) {
        if (value == null || value.isEmpty() || value.equals("false")) {
            return false;
        }
        if (value.equals("true")) {
            return true;
        }
        throw MealPlanApiException.invalid("createOnly", "must be true or false");
    }

    @DELETE
    @Path("/entries/{date}/{slotId}")
    public Response deleteEntry(@PathParam("date") String date, @PathParam("slotId") String slotId) {
        LocalDate day = date("date", date);
        if (!MealSlot.isValidId(slotId) || !plan.delete(day, slotId)) {
            throw MealPlanApiException.notFound("Meal entry");
        }
        return noContent();
    }

    // ---- autocomplete ------------------------------------------------------------------------

    @GET
    @Path("/suggestions")
    public Response suggestions(@QueryParam("q") String query, @QueryParam("limit") String limit) {
        String q = query == null ? "" : query;
        if (q.length() > MAX_QUERY_LENGTH) {
            throw MealPlanApiException.invalid("q", "must have at most " + MAX_QUERY_LENGTH + " characters");
        }
        int max = DEFAULT_SUGGESTIONS;
        if (limit != null) {
            try {
                max = Integer.parseInt(limit);
            } catch (NumberFormatException e) {
                throw MealPlanApiException.invalid("limit", "must be a whole number");
            }
            if (max < 1 || max > 50) {
                throw MealPlanApiException.invalid("limit", "must be 1..50");
            }
        }
        return json(200, MealJson.suggestions(plan.suggest(q, max)));
    }

    // ---- helpers -----------------------------------------------------------------------------

    static LocalDate date(String field, String value) {
        LocalDate date;
        try {
            date = LocalDate.parse(value == null ? "" : value);
        } catch (DateTimeParseException e) {
            throw MealPlanApiException.invalid(field, "must be a date YYYY-MM-DD");
        }
        // ISO parsing also accepts "+10000-01-01" and "-0001-01-01"; the week math and the UI use years 1..9999
        if (date.getYear() < 1 || date.getYear() > 9999) {
            throw MealPlanApiException.invalid(field, "must be a date YYYY-MM-DD with a year 1..9999");
        }
        return date;
    }

    static IsoWeek isoWeek(String field, String value) {
        try {
            return IsoWeek.parse(value);
        } catch (IllegalArgumentException e) {
            throw MealPlanApiException.invalid(field, "must be an ISO week such as 2026-W05");
        }
    }

    private static IsoWeek previous(IsoWeek week) {
        try {
            return week.previous();
        } catch (IllegalArgumentException e) {
            throw MealPlanApiException.invalid("week", "has no previous week");
        }
    }

    /** The zone of "today"; {@code null} = Europe/Berlin. Only IANA region ids and UTC. */
    static ZoneId zone(String value) {
        if (value == null || value.isBlank()) {
            return MealWeeks.DEFAULT_ZONE;
        }
        if (value.length() > 64 || !ZONE.matcher(value).matches()
                || !(value.equals("UTC") || ZoneId.getAvailableZoneIds().contains(value))) {
            throw MealPlanApiException.invalid("zone", "unknown time zone");
        }
        return ZoneId.of(value);
    }

    static ConflictPolicy policy(String value) {
        if (value == null) {
            return ConflictPolicy.FAIL;
        }
        return switch (value) {
            case "fail" -> ConflictPolicy.FAIL;
            case "skip-existing" -> ConflictPolicy.SKIP_EXISTING;
            case "overwrite" -> ConflictPolicy.OVERWRITE;
            default -> throw MealPlanApiException.invalid("policy", "must be one of fail, skip-existing, overwrite");
        };
    }

    private static String requireSlotId(String id) {
        if (!MealSlot.isValidId(id)) {
            throw new MealSlotNotFoundException(id);
        }
        return id;
    }

    /** Runs a service call; an {@link IllegalArgumentException} (after its rollback) becomes 400 on {@code field}. */
    private static <T> T validated(String field, Supplier<T> call) {
        try {
            return call.get();
        } catch (IllegalArgumentException e) {
            throw MealPlanApiException.invalid(field, e.getMessage());
        }
    }

    private static Response json(int status, JsonStructure body) {
        return ApiResponses.json(status, body);
    }

    private static Response noContent() {
        return ApiResponses.noContent();
    }
}
