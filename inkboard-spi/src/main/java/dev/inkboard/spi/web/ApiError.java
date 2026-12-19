package dev.inkboard.spi.web;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An error of a REST resource (core or module). The core maps it to the API's error body
 * {@code {"code": "...", "message": "...", "fields": {...}, "current": ...}} with the given HTTP status
 * ({@link #body()}, {@link ApiResponses#error(ApiError)}): a detail {@code "url: must be an http or https URL"}
 * becomes the field entry {@code "url": "must be an http or https URL"}. Thrown inside a {@code @Transactional}
 * method it rolls the transaction back.
 */
public class ApiError extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;
    private final List<String> details;
    private final long retryAfterSeconds;
    private final transient JsonValue current;

    public ApiError(int status, String code, String message) {
        this(status, code, message, List.of(), 0, null);
    }

    public ApiError(int status, String code, String message, List<String> details) {
        this(status, code, message, details, 0, null);
    }

    public ApiError(int status, String code, String message, List<String> details, long retryAfterSeconds) {
        this(status, code, message, details, retryAfterSeconds, null);
    }

    /**
     * @param retryAfterSeconds value of the {@code Retry-After} header, 0 for none
     * @param current the server's current version of the resource (409), or {@code null}
     */
    public ApiError(int status, String code, String message, List<String> details, long retryAfterSeconds,
            JsonValue current) {
        super(message);
        this.status = status;
        this.code = code;
        this.details = List.copyOf(details);
        this.retryAfterSeconds = retryAfterSeconds;
        this.current = current;
    }

    /** 400 {@code validation_failed} with {@code "<field>: <problem>"} details. */
    public static ApiError invalid(List<String> details) {
        return new ApiError(400, "validation_failed", "The request is not valid", details);
    }

    public static ApiError invalid(String detail) {
        return invalid(List.of(detail));
    }

    /** 400 {@code invalid_json}: the body is missing, not JSON or not of the required shape. */
    public static ApiError badJson(String message) {
        return new ApiError(400, "invalid_json", message);
    }

    /**
     * 400 {@code unknown_person}: an assignment named a person that does not exist (any more). The answer to
     * a person reference whose row is gone when the write reaches the database: the foreign key to
     * {@code core_person} fails with SQL state 23503 (e.g. the person was deleted concurrently).
     *
     * @param field the request field, e.g. {@code "personId"}
     */
    public static ApiError unknownPerson(String field) {
        return new ApiError(400, "unknown_person", "The person does not exist (any more)",
                List.of(field + ": no such person"));
    }

    public static ApiError notFound(String what) {
        return new ApiError(404, "not_found", what + " not found");
    }

    public static ApiError conflict(String code, String message) {
        return new ApiError(409, code, message);
    }

    /** 409 {@code conflict} carrying the server's current version of the resource. */
    public static ApiError conflict(String message, JsonValue current) {
        return new ApiError(409, "conflict", message, List.of(), 0, current);
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public List<String> details() {
        return details;
    }

    /** Value of the {@code Retry-After} header, 0 for none. */
    public long retryAfterSeconds() {
        return retryAfterSeconds;
    }

    /** The server's current version of the resource (409), or {@code null}. */
    public JsonValue current() {
        return current;
    }

    /** The JSON error body of this error. */
    public JsonObject body() {
        return body(code, getMessage(), details, current);
    }

    /**
     * {@code {code, message, fields?, current?}}. Each detail {@code "<field path>: <problem>"} becomes an entry
     * of {@code fields}; a detail without a path goes under {@code ""}. Problems of the same field are joined
     * with {@code "; "}.
     */
    public static JsonObject body(String code, String message, List<String> details, JsonValue current) {
        JsonObjectBuilder body = Json.createObjectBuilder().add("code", code).add("message", message);
        if (!details.isEmpty()) {
            body.add("fields", fields(details));
        }
        if (current != null) {
            body.add("current", current);
        }
        return body.build();
    }

    /** The {@code fields} object of {@code "<field path>: <problem>"} details. */
    public static JsonObjectBuilder fields(List<String> details) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String detail : details) {
            int colon = detail.indexOf(": ");
            String key = colon > 0 ? detail.substring(0, colon) : "";
            String problem = colon > 0 ? detail.substring(colon + 2) : detail;
            fields.merge(key, problem, (a, b) -> a + "; " + b);
        }
        JsonObjectBuilder json = Json.createObjectBuilder();
        fields.forEach(json::add);
        return json;
    }
}
