package dev.inkboard.mealplan.web;

import dev.inkboard.mealplan.domain.CopyConflictException;
import dev.inkboard.mealplan.domain.MealSlotExistsException;
import dev.inkboard.mealplan.domain.MealSlotInUseException;
import dev.inkboard.mealplan.domain.MealSlotNotFoundException;
import dev.inkboard.spi.web.ApiResponses;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import java.util.Map;

/**
 * JAX-RS exception mappers of the meal plan API. They are more specific than the core's catch-all
 * mapper, so JAX-RS picks them for these exception types. They run after the resource method has
 * returned, i.e. <b>outside</b> the transaction of the service call: {@code copyWeek} throws
 * {@link CopyConflictException} through its {@code @Transactional} boundary, the transaction rolls
 * back (nothing of the copy stays), and only then the 409 is built here.
 */
public final class MealPlanExceptionMappers {

    static final String JSON = ApiResponses.JSON;

    private MealPlanExceptionMappers() {
    }

    /** {@code {code, message, fields?, current?}} with {@code Cache-Control: no-store}. */
    static Response error(int status, String code, String message, Map<String, String> fields, JsonValue current) {
        return ApiResponses.error(new MealPlanApiException(status, code, message, fields, current));
    }

    @Provider
    public static class Api implements ExceptionMapper<MealPlanApiException> {

        @Override
        public Response toResponse(MealPlanApiException e) {
            return ApiResponses.error(e);
        }
    }

    /** 409 {@code conflict}; {@code current.conflicts} lists every conflicting day and slot with both texts. */
    @Provider
    public static class CopyConflict implements ExceptionMapper<CopyConflictException> {

        @Override
        public Response toResponse(CopyConflictException e) {
            JsonObject current = Json.createObjectBuilder().add("conflicts", MealJson.conflicts(e.conflicts())).build();
            return error(409, "conflict", e.getMessage(), Map.of(), current);
        }
    }

    @Provider
    public static class SlotNotFound implements ExceptionMapper<MealSlotNotFoundException> {

        @Override
        public Response toResponse(MealSlotNotFoundException e) {
            return error(404, "not_found", e.getMessage(), Map.of(), null);
        }
    }

    /** 409 {@code slot_in_use}: the slot has entries; deactivate it instead. */
    @Provider
    public static class SlotInUse implements ExceptionMapper<MealSlotInUseException> {

        @Override
        public Response toResponse(MealSlotInUseException e) {
            return error(409, "slot_in_use", e.getMessage(), Map.of(), null);
        }
    }

    /** 409 {@code slot_exists}. */
    @Provider
    public static class SlotExists implements ExceptionMapper<MealSlotExistsException> {

        @Override
        public Response toResponse(MealSlotExistsException e) {
            return error(409, "slot_exists", e.getMessage(), Map.of("id", "exists"), null);
        }
    }
}
