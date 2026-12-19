package dev.inkboard.core.web;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.Json;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Error bodies in the shape of the frontend contract: {code, message, fields, current}. */
class ResponsesTest {

    @Test
    void detailsBecomeFieldsAndProblemsOfOneFieldAreJoined() {
        assertThat(Responses.fields(List.of("name: required", "widgets[2].config.days: must be at most 14",
                "name: too long", "something without a field")).build().toString())
                .isEqualTo("{\"name\":\"required; too long\",\"widgets[2].config.days\":\"must be at most 14\","
                        + "\"\":\"something without a field\"}");
    }

    @Test
    void theBodyHasCodeMessageAndOptionallyFieldsAndCurrent() {
        assertThat(Responses.errorBody("unauthorized", "Login required", List.of(), null).toString())
                .isEqualTo("{\"code\":\"unauthorized\",\"message\":\"Login required\"}");
        assertThat(Responses.errorBody("conflict", "changed", List.of(),
                Json.createObjectBuilder().add("version", 3).build()).toString())
                .isEqualTo("{\"code\":\"conflict\",\"message\":\"changed\",\"current\":{\"version\":3}}");
        assertThat(Responses.errorBody("validation_failed", "invalid", List.of("name: required"), null).toString())
                .isEqualTo("{\"code\":\"validation_failed\",\"message\":\"invalid\",\"fields\":{\"name\":\"required\"}}");
    }
}
