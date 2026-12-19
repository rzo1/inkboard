package dev.inkboard.mealplan.testsupport;

import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonStructure;
import jakarta.ws.rs.core.Response;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

/** Helpers for calling the resource directly: request bodies and response bodies as JSON. */
public final class Http {

    private Http() {
    }

    public static byte[] body(String json) {
        return json.getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] body(JsonStructure json) {
        return body(json.toString());
    }

    public static JsonObject object(Response response) {
        try (JsonReader reader = Json.createReader(new StringReader((String) response.getEntity()))) {
            return reader.readObject();
        }
    }

    public static JsonArray array(Response response) {
        try (JsonReader reader = Json.createReader(new StringReader((String) response.getEntity()))) {
            return reader.readArray();
        }
    }
}
