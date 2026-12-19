package dev.inkboard.spi.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.json.Json;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class ApiErrorTest {

    @Test
    void bodyTurnsDetailsIntoFieldsAndKeepsCurrent() {
        ApiError error = new ApiError(409, "conflict", "changed", List.of("name: required", "name: too long", "oops"),
                0, Json.createObjectBuilder().add("id", "1").build());

        assertThat(error.body().toString()).isEqualTo("{\"code\":\"conflict\",\"message\":\"changed\","
                + "\"fields\":{\"name\":\"required; too long\",\"\":\"oops\"},\"current\":{\"id\":\"1\"}}");
        assertThat(ApiError.notFound("Commute").body().toString())
                .isEqualTo("{\"code\":\"not_found\",\"message\":\"Commute not found\"}");
    }

    @Test
    void pathIdsAcceptOnlyDatabaseIds() {
        assertThat(PathIds.require("42", "Commute")).isEqualTo(42L);
        for (String bad : new String[] {null, "", "0", "01", "-1", "1x", "1234567890123456789"}) {
            assertThatThrownBy(() -> PathIds.require(bad, "Commute")).isInstanceOfSatisfying(ApiError.class,
                    e -> assertThat(e.status()).isEqualTo(404));
        }
    }

    @Test
    void jsonBodiesAreLimitedAndStrictUtf8() {
        assertThat(JsonRequests.object("{\"a\":1}".getBytes(StandardCharsets.UTF_8), 16).getInt("a")).isEqualTo(1);
        assertThatThrownBy(() -> JsonRequests.object("{\"a\":\"0123456789\"}".getBytes(StandardCharsets.UTF_8), 16))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.status()).isEqualTo(413));
        assertThatThrownBy(() -> JsonRequests.object(new byte[] {'{', '"', (byte) 0xC3, '"', '}'}, 16))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.code()).isEqualTo("invalid_json"));
        assertThatThrownBy(() -> JsonRequests.object("[1]".getBytes(StandardCharsets.UTF_8), 16))
                .isInstanceOfSatisfying(ApiError.class, e -> assertThat(e.code()).isEqualTo("invalid_json"));
    }
}
