package dev.inkboard.mealplan.web;

import dev.inkboard.spi.web.ApiError;
import jakarta.json.JsonValue;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An error of the meal plan API: the SPI's {@link ApiError} (same body {@code {code, message, fields?, current?}})
 * with its field problems also as a map. Mapped by {@link MealPlanExceptionMappers.Api}.
 */
public class MealPlanApiException extends ApiError {

    private static final long serialVersionUID = 1L;

    public MealPlanApiException(int status, String code, String message, Map<String, String> fields, JsonValue current) {
        super(status, code, message, details(fields), 0, current);
    }

    private MealPlanApiException(ApiError error) {
        super(error.status(), error.code(), error.getMessage(), error.details(), error.retryAfterSeconds(),
                error.current());
    }

    /** {@code error} as a meal plan error (the SPI's JSON readers throw plain {@link ApiError}s). */
    static MealPlanApiException of(ApiError error) {
        return error instanceof MealPlanApiException own ? own : new MealPlanApiException(error);
    }

    /** 400 {@code validation_failed} with one field problem. */
    public static MealPlanApiException invalid(String field, String problem) {
        return new MealPlanApiException(400, "validation_failed", "The request is not valid", Map.of(field, problem), null);
    }

    public static MealPlanApiException invalidJson(String message) {
        return new MealPlanApiException(400, "invalid_json", message, Map.of(), null);
    }

    public static MealPlanApiException notFound(String what) {
        return new MealPlanApiException(404, "not_found", what + " not found", Map.of(), null);
    }

    /** The field problems, field to problem. */
    public Map<String, String> fields() {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String detail : details()) {
            int colon = detail.indexOf(": ");
            fields.merge(colon > 0 ? detail.substring(0, colon) : "", colon > 0 ? detail.substring(colon + 2) : detail,
                    (a, b) -> a + "; " + b);
        }
        return fields;
    }

    private static List<String> details(Map<String, String> fields) {
        List<String> details = new ArrayList<>();
        if (fields != null) {
            fields.forEach((field, problem) -> details.add(field + ": " + problem));
        }
        return details;
    }
}
