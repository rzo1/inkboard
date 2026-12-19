package dev.inkboard.spi.web;

import jakarta.json.JsonStructure;
import jakarta.ws.rs.core.Response;

/** Responses of the REST API (core and modules): JSON as UTF-8 text, never cached. */
public final class ApiResponses {

    public static final String JSON = "application/json;charset=UTF-8";
    public static final String NO_STORE = "no-store";

    private ApiResponses() {
    }

    public static Response json(int status, JsonStructure body) {
        return json(status, body.toString());
    }

    /** {@code body} is finished JSON text. */
    public static Response json(int status, String body) {
        return Response.status(status).entity(body).type(JSON).header("Cache-Control", NO_STORE).build();
    }

    public static Response noContent() {
        return Response.noContent().header("Cache-Control", NO_STORE).build();
    }

    /** The error body of {@code error} ({@link ApiError#body()}) with its status and {@code Retry-After}. */
    public static Response error(ApiError error) {
        return errorBuilder(error).build();
    }

    /** {@link #error(ApiError)} as a builder, for further headers. */
    public static Response.ResponseBuilder errorBuilder(ApiError error) {
        Response.ResponseBuilder response = Response.status(error.status()).entity(error.body().toString()).type(JSON)
                .header("Cache-Control", NO_STORE);
        if (error.retryAfterSeconds() > 0) {
            response.header("Retry-After", error.retryAfterSeconds());
        }
        return response;
    }
}
