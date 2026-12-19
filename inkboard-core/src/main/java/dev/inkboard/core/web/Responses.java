package dev.inkboard.core.web;

import dev.inkboard.spi.web.ApiError;
import dev.inkboard.spi.web.ApiResponses;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonStructure;
import jakarta.json.JsonValue;
import jakarta.ws.rs.core.Response;
import java.util.List;

/** Builds the responses of the REST API: JSON as UTF-8 text, never cached (the SPI's {@link ApiResponses}). */
public final class Responses {

    public static final String JSON = ApiResponses.JSON;
    public static final String NO_STORE = ApiResponses.NO_STORE;

    private Responses() {
    }

    public static Response json(JsonStructure body) {
        return json(200, body);
    }

    public static Response json(int status, JsonStructure body) {
        return ApiResponses.json(status, body);
    }

    public static Response json(JsonObjectBuilder body) {
        return json(200, body.build());
    }

    public static Response error(int status, String code, String message) {
        return error(status, code, message, List.of()).build();
    }

    public static Response.ResponseBuilder error(int status, String code, String message, List<String> details) {
        return error(status, code, message, details, null);
    }

    /** {@code {code, message, fields?, current?}} ({@link ApiError#body(String, String, List, JsonValue)}). */
    public static Response.ResponseBuilder error(int status, String code, String message, List<String> details,
            JsonValue current) {
        return ApiResponses.errorBuilder(new ApiError(status, code, message, details, 0, current));
    }

    static JsonObject errorBody(String code, String message, List<String> details, JsonValue current) {
        return ApiError.body(code, message, details, current);
    }

    static JsonObjectBuilder fields(List<String> details) {
        return ApiError.fields(details);
    }

    public static Response png(byte[] image) {
        return Response.ok(image, "image/png")
                .header("Cache-Control", NO_STORE)
                .header("Content-Length", image.length)
                .build();
    }

    public static Response noContent() {
        return ApiResponses.noContent();
    }
}
