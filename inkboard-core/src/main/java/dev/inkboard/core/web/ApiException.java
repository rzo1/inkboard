package dev.inkboard.core.web;

import dev.inkboard.spi.web.ApiError;
import jakarta.json.JsonValue;
import java.util.List;

/**
 * The core's name for the SPI's {@link ApiError} (same body, same mapping by {@link ApiExceptionMapper}); kept so
 * the core's services can migrate gradually. New code throws {@link ApiError}.
 */
public class ApiException extends ApiError {

    private static final long serialVersionUID = 1L;

    public ApiException(int status, String code, String message) {
        super(status, code, message);
    }

    public ApiException(int status, String code, String message, List<String> details) {
        super(status, code, message, details);
    }

    public ApiException(int status, String code, String message, List<String> details, long retryAfterSeconds) {
        super(status, code, message, details, retryAfterSeconds);
    }

    private ApiException(int status, String code, String message, JsonValue current) {
        super(status, code, message, List.of(), 0, current);
    }

    /** 409 {@code conflict} carrying the server's current version of the resource. */
    public static ApiException conflict(String message, JsonValue current) {
        return new ApiException(409, "conflict", message, current);
    }

    public static ApiException badRequest(String code, String message) {
        return new ApiException(400, code, message);
    }

    /** 400 {@code validation_failed} with one field problem, {@code "<field>: <problem>"}. */
    public static ApiException invalid(String detail) {
        return new ApiException(400, "validation_failed", "The request is not valid", List.of(detail));
    }

    public static ApiException notFound(String what) {
        return new ApiException(404, "not_found", what + " not found");
    }
}
