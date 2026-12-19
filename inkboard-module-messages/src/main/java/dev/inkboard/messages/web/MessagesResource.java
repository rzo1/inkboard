package dev.inkboard.messages.web;

import dev.inkboard.messages.doc.DocumentParser;
import dev.inkboard.messages.doc.RichDocument;
import dev.inkboard.messages.render.Glyphs;
import dev.inkboard.messages.store.Message;
import dev.inkboard.messages.store.MessageService;
import dev.inkboard.messages.widget.MessageWidget;
import dev.inkboard.spi.person.PersonDirectory;
import dev.inkboard.spi.render.BundledFonts;
import dev.inkboard.spi.render.WidgetPreviews;
import dev.inkboard.spi.util.Causes;
import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.ApiResponses;
import dev.inkboard.spi.web.JsonRequests;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonStructure;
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
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Admin API of the messages module. Session and CSRF are enforced by the core for everything under
 * {@code /api/admin}.
 *
 * <pre>
 * GET    /api/admin/messages                     Message[] by title   ?zone=Europe/Berlin (for activeNow)
 * POST   /api/admin/messages                     {title, content, enabled?, tags?, addressees?, schedule?} -> 201 Message
 *                                                 (an addressee that is no person: 400 unknown_person)
 * GET    /api/admin/messages/tags                string[]
 * POST   /api/admin/messages/validate            {content} -> {content (normalized), warnings}
 * POST   /api/admin/messages/preview.png         {content, w, h, targetId?, locale?, config?, addressees?} ?at=ISO: draft
 *                                                 (headers X-Inkboard-Unsupported-Characters, X-Inkboard-Marks-Trimmed)
 * GET    /api/admin/messages/{id}                Message
 * PUT    /api/admin/messages/{id}                {version, title, content, enabled, tags, addressees, schedule} -> Message / 409
 * PATCH  /api/admin/messages/{id}                {enabled} -> Message
 * DELETE /api/admin/messages/{id}                204
 * GET    /api/admin/messages/{id}/preview.png    ?w&amp;h&amp;targetId&amp;locale: the saved message in a widget of that size
 * </pre>
 * Previews go through the core's render pipeline ({@link WidgetPreviews}) with the real widget
 * code ({@link MessageWidget#draft}); the header {@value #UNSUPPORTED_HEADER} lists the code points
 * that are drawn as a placeholder.
 */
@Path("/admin/messages")
public class MessagesResource {

    public static final String JSON = ApiResponses.JSON;
    public static final String UNSUPPORTED_HEADER = "X-Inkboard-Unsupported-Characters";
    /** On a draft preview: combining marks beyond the maximum per character were dropped (value: the maximum). */
    public static final String MARKS_TRIMMED_HEADER = "X-Inkboard-Marks-Trimmed";
    static final ZoneId DEFAULT_ZONE = ZoneId.of("Europe/Berlin");
    static final int MAX_BODY_BYTES = 1024 * 1024;

    private static final Set<String> PREVIEW_KEYS = Set.of("content", "w", "h", "targetId", "locale", "config",
            "addressees");

    @Inject
    private MessageService messages;

    @Inject
    private MessageWidget widget;

    @Inject
    private WidgetPreviews previews;

    @Inject
    private Clock clock;

    @Inject
    private PersonDirectory persons;

    @GET
    public Response list(@QueryParam("zone") String zone) {
        return respond(() -> {
            ZoneId tz = zone(zone);
            Instant now = clock.instant();
            JsonArrayBuilder array = Json.createArrayBuilder();
            for (Message message : messages.messages()) {
                array.add(MessageJson.message(message, now, tz));
            }
            return json(200, array.build());
        });
    }

    @POST
    @Consumes("application/json")
    public Response create(byte[] body, @QueryParam("zone") String zone) {
        return respond(() -> {
            JsonObject json = object(body);
            Message.Data data = MessageJson.data(json);
            requirePersons(data.addressees());
            Message created = messages.create(data);
            return json(201, MessageJson.message(created, clock.instant(), zone(zone),
                    MessageJson.marksTrimmed(json.get("content"))).build());
        });
    }

    @GET
    @Path("/tags")
    public Response tags() {
        return respond(() -> {
            JsonArrayBuilder array = Json.createArrayBuilder();
            messages.tags().forEach(array::add);
            return json(200, array.build());
        });
    }

    /** Checks and normalizes a document without saving it; the editor shows the warnings. */
    @POST
    @Path("/validate")
    @Consumes("application/json")
    public Response validate(byte[] body) {
        return respond(() -> {
            JsonObject json = object(body);
            for (String key : json.keySet()) {
                if (!"content".equals(key)) {
                    throw ApiError.invalid(safe(key) + ": unknown key");
                }
            }
            RichDocument document = document(json.get("content"));
            return json(200, Json.createObjectBuilder().add("content", document.toJson())
                    .add("blank", document.isBlank())
                    .add("warnings", MessageJson.warnings(document, MessageJson.marksTrimmed(json.get("content")))).build());
        });
    }

    /** An unsaved message in a widget of {@code w x h} cells, through the core's render pipeline. */
    @POST
    @Path("/preview.png")
    @Consumes("application/json")
    public Response draftPreview(byte[] body, @QueryParam("at") String at) {
        return respond(() -> {
            JsonObject json = object(body);
            List<String> problems = new ArrayList<>();
            for (String key : json.keySet()) {
                if (!PREVIEW_KEYS.contains(key)) {
                    problems.add(safe(key) + ": unknown key");
                }
            }
            RichDocument document;
            try {
                document = json.containsKey("content") ? DocumentParser.parse(json.get("content"), "content")
                        : RichDocument.EMPTY;
            } catch (DocumentParser.InvalidDocumentException e) {
                problems.addAll(e.problems());
                document = RichDocument.EMPTY;
            }
            int w = size(json, "w", 6, 12, problems);
            int h = size(json, "h", 4, 40, problems);
            String targetId = optionalString(json, "targetId", problems);
            Locale locale = locale(optionalString(json, "locale", problems), problems);
            JsonObject config = JsonValue.EMPTY_JSON_OBJECT;
            JsonValue configValue = json.get("config");
            if (configValue instanceof JsonObject object) {
                config = object;
                widget.draft(() -> RichDocument.EMPTY).configSchema().validate(object)
                        .forEach(problem -> problems.add("config." + problem));
            } else if (configValue != null && configValue != JsonValue.NULL) {
                problems.add("config: must be an object");
            }
            List<Long> addressees = MessageJson.addressees(json.get("addressees"), "addressees", problems);
            if (!problems.isEmpty()) {
                throw ApiError.invalid(problems);
            }
            requirePersons(addressees);
            return png(document, addressees, config, w, h, targetId, locale, instant(at),
                    json.containsKey("content") && MessageJson.marksTrimmed(json.get("content")));
        });
    }

    @GET
    @Path("/{id}")
    public Response get(@PathParam("id") String id, @QueryParam("zone") String zone) {
        return respond(() -> json(200, MessageJson.message(require(id), clock.instant(), zone(zone)).build()));
    }

    @PUT
    @Path("/{id}")
    @Consumes("application/json")
    public Response update(@PathParam("id") String id, byte[] body, @QueryParam("zone") String zone) {
        return respond(() -> {
            JsonObject json = object(body);
            require(id);
            JsonValue version = json.get("version");
            if (!(version instanceof JsonNumber number) || !number.isIntegral()
                    || number.bigDecimalValue().compareTo(java.math.BigDecimal.ZERO) < 0
                    || number.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
                // exact range check: intValue() would wrap 2^32 + 1 around to 1
                throw ApiError.invalid("version: required, a whole number from 0 to " + Integer.MAX_VALUE);
            }
            Message.Data data = MessageJson.data(json);
            requirePersons(data.addressees());
            try {
                return json(200, MessageJson.message(messages.update(id, number.intValue(), data), clock.instant(),
                        zone(zone), MessageJson.marksTrimmed(json.get("content"))).build());
            } catch (RuntimeException e) {
                throw conflictOr(e, id, zone);
            }
        });
    }

    /**
     * A concurrent change ({@link MessageService.ConflictException}, or an {@link
     * jakarta.persistence.OptimisticLockException} that only showed at commit, also wrapped by the transaction
     * interceptor) becomes 409 {@code conflict} with the current message, or 404 if it is gone by now; anything
     * else is returned unchanged.
     */
    private RuntimeException conflictOr(RuntimeException e, String id, String zone) {
        MessageService.ConflictException conflict = null;
        for (Throwable cause : Causes.chain(e)) {
            if (cause instanceof MessageService.ConflictException found) {
                conflict = found;
                break;
            } else if (cause instanceof jakarta.persistence.OptimisticLockException) {
                conflict = new MessageService.ConflictException(null);
                break;
            }
        }
        if (conflict == null) {
            return e;
        }
        Message current = conflict.current() != null ? conflict.current() : require(id);
        return ApiError.conflict("The message was changed in the meantime",
                MessageJson.message(current, clock.instant(), zone(zone)).build());
    }

    /** {@code {enabled}}: the toggle of the list. */
    @PATCH
    @Path("/{id}")
    @Consumes("application/json")
    public Response patch(@PathParam("id") String id, byte[] body, @QueryParam("zone") String zone) {
        return respond(() -> {
            JsonObject json = object(body);
            JsonValue enabled = json.get("enabled");
            if (json.size() != 1 || (enabled != JsonValue.TRUE && enabled != JsonValue.FALSE)) {
                throw ApiError.invalid("enabled: required, true or false (nothing else)");
            }
            Message changed;
            try {
                changed = messages.setEnabled(id, enabled == JsonValue.TRUE);
            } catch (RuntimeException e) {
                throw conflictOr(e, id, zone);
            }
            return json(200, MessageJson.message(changed, clock.instant(), zone(zone)).build());
        });
    }

    @DELETE
    @Path("/{id}")
    public Response delete(@PathParam("id") String id) {
        return respond(() -> {
            try {
                messages.delete(id);
            } catch (RuntimeException e) {
                throw conflictOr(e, id, null);
            }
            return ApiResponses.noContent();
        });
    }

    /** The saved message (whatever its schedule) in a widget of {@code w x h} cells. */
    @GET
    @Path("/{id}/preview.png")
    public Response savedPreview(@PathParam("id") String id, @QueryParam("w") String w, @QueryParam("h") String h,
            @QueryParam("targetId") String targetId, @QueryParam("locale") String locale) {
        return respond(() -> {
            Message message = require(id);
            List<String> problems = new ArrayList<>();
            int width = sizeParam(w, "w", 6, 12, problems);
            int height = sizeParam(h, "h", 4, 40, problems);
            Locale parsed = locale(locale, problems);
            if (!problems.isEmpty()) {
                throw ApiError.invalid(problems);
            }
            return png(message.content(), message.addressees(), JsonValue.EMPTY_JSON_OBJECT, width, height,
                    targetId == null || targetId.isBlank() ? null : targetId, parsed, null);
        });
    }

    // ---- helpers ------------------------------------------------------------------------------

    private Response png(RichDocument document, List<Long> addressees, JsonObject config, int w, int h,
            String targetId, Locale locale, Instant at) {
        return png(document, addressees, config, w, h, targetId, locale, at, false);
    }

    private Response png(RichDocument document, List<Long> addressees, JsonObject config, int w, int h,
            String targetId, Locale locale, Instant at, boolean marksTrimmed) {
        byte[] image;
        try {
            image = previews.widgetPng(widget.draft(() -> document, addressees), config, w, h, targetId, locale, at);
        } catch (NoSuchElementException e) {
            throw ApiError.notFound("Target");
        }
        String unsupported = Glyphs.unsupported(document, BundledFonts.get()).stream()
                .map(cluster -> cluster.codePoints().mapToObj(dev.inkboard.messages.doc.DocumentText::hex)
                        .collect(Collectors.joining(" ")))
                .limit(20).collect(Collectors.joining(","));
        Response.ResponseBuilder response = Response.ok(image, "image/png").header("Cache-Control", "no-store")
                .header("Content-Length", image.length);
        if (!unsupported.isEmpty()) {
            response.header(UNSUPPORTED_HEADER, unsupported);
        }
        if (marksTrimmed) {
            response.header(MARKS_TRIMMED_HEADER, String.valueOf(DocumentParser.MAX_COMBINING_MARKS));
        }
        return response.build();
    }

    /** Runs a resource method; problems of this module become their JSON answers. */
    static Response respond(Supplier<Response> action) {
        try {
            return action.get();
        } catch (RuntimeException e) {
            // the transaction interceptor may wrap what a @Transactional service throws
            for (Throwable cause : Causes.chain(e)) {
                if (cause instanceof ApiError problem) {
                    return ApiResponses.error(problem);
                }
                if (cause instanceof MessageService.NotFoundException) {
                    return ApiResponses.error(ApiError.notFound("Message"));
                }
                if (cause instanceof MessageService.UnknownPersonException) {
                    // a person deleted while the message was saved: the foreign key refused the addressee
                    return ApiResponses.error(unknownPerson(List.of()));
                }
            }
            throw e;
        }
    }

    /** 400 {@code unknown_person}: an addressee is not a person of the household (any more). */
    private static ApiError unknownPerson(List<Long> ids) {
        List<String> details = ids.isEmpty() ? List.of("addressees: a person does not exist (any more)")
                : List.of("addressees: no such person: " + String.join(", ", ids.stream().map(String::valueOf).toList()));
        return new ApiError(400, "unknown_person", "An addressee person does not exist", details);
    }

    /** 400 {@code unknown_person} if one of the ids is not a person of the household. */
    private void requirePersons(List<Long> ids) {
        List<Long> unknown = ids.stream().filter(id -> persons.find(id).isEmpty()).toList();
        if (!unknown.isEmpty()) {
            throw unknownPerson(unknown);
        }
    }

    private Message require(String id) {
        return messages.find(id).orElseThrow(() -> ApiError.notFound("Message"));
    }

    private static RichDocument document(JsonValue value) {
        if (value == null) {
            throw ApiError.invalid("content: required");
        }
        try {
            return DocumentParser.parse(value, "content");
        } catch (DocumentParser.InvalidDocumentException e) {
            throw ApiError.invalid(e.problems());
        }
    }

    static JsonObject object(byte[] body) {
        return JsonRequests.object(body, MAX_BODY_BYTES);
    }

    private static Response json(int status, JsonStructure body) {
        return ApiResponses.json(status, body);
    }

    private static int size(JsonObject json, String key, int defaultValue, int max, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return defaultValue;
        }
        if (value instanceof JsonNumber number && number.isIntegral() && number.bigDecimalValue().signum() > 0
                && number.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(max)) <= 0) {
            return number.intValue();
        }
        problems.add(key + ": must be a whole number 1.." + max);
        return defaultValue;
    }

    private static int sizeParam(String value, String key, int defaultValue, int max, List<String> problems) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            int parsed = Integer.parseInt(value.strip());
            if (parsed >= 1 && parsed <= max) {
                return parsed;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        problems.add(key + ": must be a whole number 1.." + max);
        return defaultValue;
    }

    private static String optionalString(JsonObject json, String key, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null || value == JsonValue.NULL) {
            return null;
        }
        if (value instanceof JsonString text && text.getString().length() <= 64) {
            return text.getString().isBlank() ? null : text.getString();
        }
        problems.add(key + ": must be a string");
        return null;
    }

    private static Locale locale(String tag, List<String> problems) {
        if (tag == null || tag.isBlank()) {
            return null;
        }
        Locale locale = Locale.forLanguageTag(tag.strip());
        if (!Set.of("de", "en").contains(locale.getLanguage())) {
            problems.add("locale: must be de or en (for example de-DE)");
            return null;
        }
        return locale;
    }

    private static ZoneId zone(String zone) {
        if (zone == null || zone.isBlank()) {
            return DEFAULT_ZONE;
        }
        try {
            return ZoneId.of(zone.strip());
        } catch (DateTimeException e) {
            throw ApiError.invalid("zone: must be a time zone id such as Europe/Berlin");
        }
    }

    private static Instant instant(String at) {
        if (at == null || at.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(at.strip()).toInstant();
        } catch (DateTimeParseException e) {
            try {
                return Instant.parse(at.strip());
            } catch (DateTimeParseException again) {
                throw ApiError.invalid("at: must be an ISO 8601 date-time with offset");
            }
        }
    }

    private static String safe(String key) {
        StringBuilder safe = new StringBuilder();
        key.codePoints().limit(40).forEach(cp -> safe.append(cp >= 0x20 && cp < 0x7F ? (char) cp : '?'));
        return safe.toString();
    }
}
