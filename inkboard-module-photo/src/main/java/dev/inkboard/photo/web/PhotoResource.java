package dev.inkboard.photo.web;

import dev.inkboard.photo.convert.PhotoConversionService;
import dev.inkboard.photo.image.PhotoRejectedException;
import dev.inkboard.photo.image.QuarterTurn;
import dev.inkboard.photo.store.Photo;
import dev.inkboard.photo.store.PhotoService;
import dev.inkboard.photo.store.PhotoSettings;
import dev.inkboard.photo.widget.PhotoWidget;
import dev.inkboard.spi.person.PersonDirectory;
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
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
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
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Admin API of the photo module. Session and CSRF are enforced by the core for everything under
 * {@code /api/admin}; the request guard lets uploads to {@value #PATH} be as large as the configured limit.
 *
 * <pre>
 * GET    /api/admin/photo/photos                  Photo[] newest first (thumbUrl per photo)
 * POST   /api/admin/photo/photos                  raw JPEG bytes (sniffed; one photo per request)
 *                                                  ?album=&amp;enabled=true -> 201 Photo
 * GET    /api/admin/photo/photos/{id}             Photo
 * PUT    /api/admin/photo/photos/{id}             {version, caption?, takenOn?, album?, tags?, persons?, enabled?, focal?}
 *                                                  -> Photo / 409 {current}
 * PATCH  /api/admin/photo/photos/{id}             {enabled} -> Photo
 * DELETE /api/admin/photo/photos/{id}             204 (the image bytes go with it)
 * POST   /api/admin/photo/photos/{id}/rotate      {version, degrees: 90|180|270 clockwise} -> Photo (new size,
 *                                                  focal point turned along) / 409 {current} / 503 busy
 * GET    /api/admin/photo/photos/{id}/thumb.jpg   JPEG thumbnail (long edge 480 px, no metadata); thumbUrl carries
 *                                                  ?v={version} so a turned photo is not served from the cache
 * GET    /api/admin/photo/photos/{id}/preview.png ?w&amp;h&amp;targetId&amp;locale&amp;at + widget options: the photo converted
 *                                                  for that target and widget size, through the render pipeline
 * GET    /api/admin/photo/albums                  string[]
 * GET    /api/admin/photo/tags                    string[]
 * GET    /api/admin/photo/settings                {maxUploadMb, maxMegapixels}
 * PUT    /api/admin/photo/settings                {maxUploadMb, maxMegapixels} -> settings
 * </pre>
 */
@Path(PhotoResource.ROOT)
public class PhotoResource {

    static final String ROOT = "/admin/photo";
    /** Path of the photo collection below {@code /api}. */
    public static final String PATH = ROOT + "/photos";

    static final int MAX_JSON_BYTES = 64 * 1024;
    private static final Set<String> PREVIEW_OPTIONS = Set.of("fit", "dither", "contrast", "sharpen", "showCaption",
            "showDate", "showPersons", "captionStyle");

    @Inject
    private PhotoService photos;

    @Inject
    private PhotoUploads uploads;

    @Inject
    private PhotoSettings settings;

    @Inject
    private PhotoConversionService conversions;

    @Inject
    private PhotoWidget widget;

    @Inject
    private WidgetPreviews previews;

    @Inject
    private PersonDirectory persons;

    @GET
    @Path("/photos")
    public Response list() {
        return respond(() -> {
            JsonArrayBuilder array = Json.createArrayBuilder();
            for (Photo photo : photos.photos()) {
                array.add(PhotoJson.photo(photo));
            }
            return ApiResponses.json(200, array.build());
        });
    }

    /**
     * One photo per request, the raw file as body. Whether it is a JPEG is decided from the bytes only; the
     * {@code Content-Type} ({@code contentType} is accepted and ignored) and the file name do not count.
     */
    @POST
    @Path("/photos")
    @Consumes("*/*")
    public Response upload(byte[] body, @HeaderParam("Content-Type") String contentType,
            @QueryParam("album") String album, @QueryParam("enabled") String enabled) {
        return respond(() -> {
            List<String> problems = new ArrayList<>();
            String albumName = PhotoJson.text(album == null ? null : Json.createValue(album), "album",
                    PhotoJson.MAX_ALBUM, problems);
            boolean on = enabled == null || enabled.isBlank() || Boolean.parseBoolean(enabled.strip());
            if (enabled != null && !enabled.isBlank() && !Set.of("true", "false").contains(enabled.strip())) {
                problems.add("enabled: must be true or false");
            }
            if (!problems.isEmpty()) {
                throw ApiError.invalid(problems);
            }
            Photo created = uploads.upload(body, albumName, on);
            return ApiResponses.json(201, PhotoJson.photo(created).build());
        });
    }

    @GET
    @Path("/photos/{id}")
    public Response get(@PathParam("id") String id) {
        return respond(() -> ApiResponses.json(200, PhotoJson.photo(require(id)).build()));
    }

    @PUT
    @Path("/photos/{id}")
    @Consumes("application/json")
    public Response update(@PathParam("id") String id, byte[] body) {
        return respond(() -> {
            JsonObject json = JsonRequests.object(body, MAX_JSON_BYTES);
            Photo current = require(id);
            JsonValue version = json.get("version");
            if (!(version instanceof JsonNumber number) || !number.isIntegral()
                    || number.bigDecimalValue().signum() < 0
                    || number.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
                throw ApiError.invalid("version: required, a whole number from 0 to " + Integer.MAX_VALUE);
            }
            Photo.Data data = PhotoJson.data(json, current);
            requirePersons(data.persons());
            Photo updated;
            try {
                updated = photos.update(id, number.intValue(), data);
            } catch (RuntimeException e) {
                throw conflictOr(e, id);
            }
            if (updated.focalX() != current.focalX() || updated.focalY() != current.focalY()) {
                conversions.conversions().evict(id);
            }
            conversions.conversions().precompute(updated, photos);
            return ApiResponses.json(200, PhotoJson.photo(updated).build());
        });
    }

    @PATCH
    @Path("/photos/{id}")
    @Consumes("application/json")
    public Response patch(@PathParam("id") String id, byte[] body) {
        return respond(() -> {
            JsonObject json = JsonRequests.object(body, MAX_JSON_BYTES);
            JsonValue enabled = json.get("enabled");
            if (json.size() != 1 || (enabled != JsonValue.TRUE && enabled != JsonValue.FALSE)) {
                throw ApiError.invalid("enabled: required, true or false (nothing else)");
            }
            try {
                return ApiResponses.json(200, PhotoJson.photo(photos.setEnabled(id, enabled == JsonValue.TRUE))
                        .build());
            } catch (RuntimeException e) {
                throw conflictOr(e, id);
            }
        });
    }

    @DELETE
    @Path("/photos/{id}")
    public Response delete(@PathParam("id") String id) {
        return respond(() -> {
            try {
                photos.delete(id);
            } catch (RuntimeException e) {
                throw conflictOr(e, id);
            }
            conversions.conversions().evict(id);
            return ApiResponses.noContent();
        });
    }

    /** Turns the photo clockwise by a quarter, half or three quarter turn; the focal point turns with it. */
    @POST
    @Path("/photos/{id}/rotate")
    @Consumes("application/json")
    public Response rotate(@PathParam("id") String id, byte[] body) {
        return respond(() -> {
            JsonObject json = JsonRequests.object(body, MAX_JSON_BYTES);
            List<String> problems = new ArrayList<>();
            for (String key : json.keySet()) {
                if (!Set.of("version", "degrees").contains(key)) {
                    problems.add(PhotoJson.safe(key) + ": unknown key");
                }
            }
            int version = wholeNumber(json.get("version"), 0, Integer.MAX_VALUE);
            if (version < 0) {
                problems.add("version: required, a whole number from 0 to " + Integer.MAX_VALUE);
            }
            int degrees = wholeNumber(json.get("degrees"), 0, 360);
            if (!QuarterTurn.valid(degrees)) {
                problems.add("degrees: required, 90, 180 or 270 (clockwise)");
            }
            if (!problems.isEmpty()) {
                throw ApiError.invalid(problems);
            }
            require(id);
            try {
                return ApiResponses.json(200, PhotoJson.photo(uploads.rotate(id, version, degrees)).build());
            } catch (RuntimeException e) {
                throw conflictOr(e, id);
            }
        });
    }

    /** A whole number in {@code min..max}, else -1. */
    private static int wholeNumber(JsonValue value, int min, int max) {
        if (value instanceof JsonNumber number && number.isIntegral()
                && number.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(min)) >= 0
                && number.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(max)) <= 0) {
            return number.intValue();
        }
        return -1;
    }

    @GET
    @Path("/photos/{id}/thumb.jpg")
    public Response thumb(@PathParam("id") String id) {
        return respond(() -> {
            byte[] jpeg = photos.thumb(id).orElseThrow(() -> ApiError.notFound("Photo"));
            // the URL carries the photo's version (PhotoJson.photo): a turned photo gets a new thumbnail URL
            return Response.ok(jpeg, "image/jpeg").header("Cache-Control", "private, max-age=86400")
                    .header("Content-Length", jpeg.length).build();
        });
    }

    /** The photo in a widget of {@code w x h} cells of a target, exactly as the widget draws it. */
    @GET
    @Path("/photos/{id}/preview.png")
    public Response preview(@PathParam("id") String id, @QueryParam("w") String w, @QueryParam("h") String h,
            @QueryParam("targetId") String targetId, @QueryParam("locale") String locale,
            @QueryParam("at") String at, @QueryParam("fit") String fit, @QueryParam("dither") String dither,
            @QueryParam("contrast") String contrast, @QueryParam("sharpen") String sharpen,
            @QueryParam("showCaption") String showCaption, @QueryParam("showDate") String showDate,
            @QueryParam("showPersons") String showPersons, @QueryParam("captionStyle") String captionStyle) {
        return respond(() -> {
            Photo photo = require(id);
            List<String> problems = new ArrayList<>();
            int width = cells(w, "w", 12, 12, problems);
            int height = cells(h, "h", 8, 40, problems);
            Locale language = locale(locale, problems);
            Instant instant = instant(at, problems);
            JsonObjectBuilder config = Json.createObjectBuilder();
            option(config, "fit", fit);
            option(config, "dither", dither);
            option(config, "contrast", contrast);
            option(config, "captionStyle", captionStyle);
            flag(config, "sharpen", sharpen, problems);
            flag(config, "showCaption", showCaption, problems);
            flag(config, "showDate", showDate, problems);
            flag(config, "showPersons", showPersons, problems);
            JsonObject options = config.build();
            WidgetPreviewsCheck.validate(widget.preview(photo).configSchema(), options, PREVIEW_OPTIONS, problems);
            if (!problems.isEmpty()) {
                throw ApiError.invalid(problems);
            }
            byte[] png;
            try {
                png = previews.widgetPng(widget.preview(photo), options, width, height,
                        targetId == null || targetId.isBlank() ? null : targetId.strip(), language, instant);
            } catch (NoSuchElementException e) {
                throw ApiError.notFound("Target");
            }
            return Response.ok(png, "image/png").header("Cache-Control", ApiResponses.NO_STORE)
                    .header("Content-Length", png.length).build();
        });
    }

    @GET
    @Path("/albums")
    public Response albums() {
        return respond(() -> {
            JsonArrayBuilder array = Json.createArrayBuilder();
            photos.albums().forEach(array::add);
            return ApiResponses.json(200, array.build());
        });
    }

    @GET
    @Path("/tags")
    public Response tags() {
        return respond(() -> {
            JsonArrayBuilder array = Json.createArrayBuilder();
            photos.tags().forEach(array::add);
            return ApiResponses.json(200, array.build());
        });
    }

    @GET
    @Path("/settings")
    public Response getSettings() {
        return respond(() -> ApiResponses.json(200, settingsJson(settings.values())));
    }

    @PUT
    @Path("/settings")
    @Consumes("application/json")
    public Response putSettings(byte[] body) {
        return respond(() -> {
            JsonObject json = JsonRequests.object(body, MAX_JSON_BYTES);
            List<String> problems = new ArrayList<>();
            for (String key : json.keySet()) {
                if (!Set.of("maxUploadMb", "maxMegapixels").contains(key)) {
                    problems.add(PhotoJson.safe(key) + ": unknown key");
                }
            }
            PhotoSettings.Values current = settings.values();
            int upload = range(json, "maxUploadMb", current.maxUploadMb(), PhotoSettings.MIN_MAX_UPLOAD_MB,
                    PhotoSettings.MAX_MAX_UPLOAD_MB, problems);
            int pixels = range(json, "maxMegapixels", current.maxMegapixels(), PhotoSettings.MIN_MAX_MEGAPIXELS,
                    PhotoSettings.MAX_MAX_MEGAPIXELS, problems);
            if (!problems.isEmpty()) {
                throw ApiError.invalid(problems);
            }
            return ApiResponses.json(200, settingsJson(settings.save(new PhotoSettings.Values(upload, pixels))));
        });
    }

    // ---- helpers ------------------------------------------------------------------------------

    private static JsonObject settingsJson(PhotoSettings.Values values) {
        return Json.createObjectBuilder().add("maxUploadMb", values.maxUploadMb())
                .add("maxMegapixels", values.maxMegapixels()).build();
    }

    private static int range(JsonObject json, String key, int current, int min, int max, List<String> problems) {
        JsonValue value = json.get(key);
        if (value == null) {
            return current;
        }
        if (value instanceof JsonNumber number && number.isIntegral()
                && number.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(min)) >= 0
                && number.bigDecimalValue().compareTo(java.math.BigDecimal.valueOf(max)) <= 0) {
            return number.intValue();
        }
        problems.add(key + ": must be a whole number from " + min + " to " + max);
        return current;
    }

    /** Runs a resource method; problems of this module become their JSON answers. */
    static Response respond(Supplier<Response> action) {
        try {
            return action.get();
        } catch (RuntimeException e) {
            for (Throwable cause : Causes.chain(e)) {
                if (cause instanceof ApiError problem) {
                    return ApiResponses.error(problem);
                }
                if (cause instanceof PhotoRejectedException rejected) {
                    return ApiResponses.error(new ApiError(rejected.reason().status(), rejected.reason().code(),
                            rejected.getMessage()));
                }
                if (cause instanceof PhotoService.NotFoundException) {
                    return ApiResponses.error(ApiError.notFound("Photo"));
                }
                if (cause instanceof PhotoService.UnknownPersonException) {
                    return ApiResponses.error(ApiError.unknownPerson("persons"));
                }
            }
            throw e;
        }
    }

    /** A concurrent change becomes 409 {@code conflict} with the current photo (404 if it is gone). */
    private RuntimeException conflictOr(RuntimeException e, String id) {
        boolean conflict = false;
        Photo current = null;
        for (Throwable cause : Causes.chain(e)) {
            if (cause instanceof PhotoService.ConflictException found) {
                conflict = true;
                current = found.current();
                break;
            }
            if (cause instanceof jakarta.persistence.OptimisticLockException) {
                conflict = true;
                break;
            }
        }
        if (!conflict) {
            return e;
        }
        Photo now = current != null ? current : require(id);
        return ApiError.conflict("The photo was changed in the meantime", PhotoJson.photo(now).build());
    }

    private void requirePersons(List<Long> ids) {
        List<Long> unknown = ids.stream().filter(id -> persons.find(id).isEmpty()).toList();
        if (!unknown.isEmpty()) {
            throw new ApiError(400, "unknown_person", "A person does not exist",
                    List.of("persons: no such person: " + String.join(", ", unknown.stream().map(String::valueOf)
                            .toList())));
        }
    }

    private Photo require(String id) {
        return photos.photo(id).orElseThrow(() -> ApiError.notFound("Photo"));
    }

    private static int cells(String value, String key, int defaultValue, int max, List<String> problems) {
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

    private static void option(JsonObjectBuilder config, String key, String value) {
        if (value != null && !value.isBlank()) {
            config.add(key, value.strip());
        }
    }

    private static void flag(JsonObjectBuilder config, String key, String value, List<String> problems) {
        if (value == null || value.isBlank()) {
            return;
        }
        switch (value.strip()) {
            case "true" -> config.add(key, true);
            case "false" -> config.add(key, false);
            default -> problems.add(key + ": must be true or false");
        }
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

    private static Instant instant(String at, List<String> problems) {
        if (at == null || at.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(at.strip()).toInstant();
        } catch (DateTimeParseException e) {
            problems.add("at: must be an ISO 8601 date-time with offset");
            return null;
        }
    }

    /** Validation of preview options against the widget's schema. */
    private static final class WidgetPreviewsCheck {

        static void validate(dev.inkboard.spi.config.ConfigSchema schema, JsonObject options, Set<String> allowed,
                List<String> problems) {
            for (String key : options.keySet()) {
                if (!allowed.contains(key)) {
                    problems.add(key + ": unknown option");
                }
            }
            schema.validate(options).forEach(problems::add);
        }
    }
}
