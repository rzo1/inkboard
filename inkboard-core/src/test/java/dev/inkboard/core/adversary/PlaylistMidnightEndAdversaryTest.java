package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.inkboard.core.target.PlaylistJson;
import dev.inkboard.core.web.ApiException;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;
import org.junit.jupiter.api.Test;

/**
 * M7 adversary: a window ending at midnight entered as {@code "00:00"} (what {@code <input type="time">} produces,
 * and what the editor itself displays for a saved {@code 24:00} end) is accepted by the editor's model
 * ({@code playlist-model.js} validateWindow: overnight, e &lt; s) but makes {@link PlaylistJson#parse} throw a raw
 * {@link IllegalArgumentException} from the {@code PageWindow} constructor. The ApiExceptionMapper turns that
 * into a 500 {@code internal_error} for both {@code PUT …/playlist} and {@code POST …/playlist/check}.
 * Expected: either accepted (as the end of the day, 24:00) or a 400 {@code validation_failed} with the field path
 * {@code entries[0].windows[0].end}; never an unchecked exception.
 */
class PlaylistMidnightEndAdversaryTest {

    private static JsonObject json(String text) {
        try (var reader = Json.createReader(new StringReader(text.replace('\'', '"')))) {
            return reader.readObject();
        }
    }

    @Test
    void aWindowEndingAt0000IsAcceptedOrAFieldErrorNeverAnUncheckedException() {
        JsonObject body = json("{'version': 0, 'entries': [{'pageId': 'p1', 'enabled': true,"
                + " 'windows': [{'start': '22:00', 'end': '00:00', 'days': ['FRI']}]}]}");

        Throwable thrown = catchThrowable(() -> PlaylistJson.parse(body, true));

        if (thrown != null) {
            assertThat(thrown).as("raw exception -> HTTP 500").isInstanceOf(ApiException.class);
            ApiException api = (ApiException) thrown;
            assertThat(api.status()).isEqualTo(400);
            assertThat(api.details()).anyMatch(detail -> detail.startsWith("entries[0].windows[0].end"));
        }
    }
}
