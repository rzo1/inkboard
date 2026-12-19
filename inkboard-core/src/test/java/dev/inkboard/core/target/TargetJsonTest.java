package dev.inkboard.core.target;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** The admin JSON of a target, in particular when its stored token cannot be decrypted. */
class TargetJsonTest {

    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private static TargetEntity target() {
        TargetEntity entity = new TargetEntity("00000000-0000-4000-8000-000000000001", NOW.toEpochMilli());
        TargetData.defaults("Küche").applyTo(entity);
        return entity;
    }

    @Test
    void aReadableTokenIsShownWithTheImagePath() {
        JsonObject json = TargetJson.target(target(), "tok", 0, TargetStatus.of(null, 300, null, null, null, NOW))
                .build();

        assertThat(json.getString("accessToken")).isEqualTo("tok");
        assertThat(json.getString("imagePath")).endsWith("/image.png?token=tok");
        assertThat(json.getBoolean("tokenUnreadable")).isFalse();
    }

    @Test
    void anUnreadableTokenIsNullAndFlaggedSoTheAdminCanRegenerateIt() {
        JsonObject json = TargetJson.target(target(), null, 0, TargetStatus.of(null, 300, null, null, null, NOW))
                .build();

        assertThat(json.get("accessToken")).isEqualTo(JsonValue.NULL);
        assertThat(json.get("imagePath")).isEqualTo(JsonValue.NULL);
        assertThat(json.getBoolean("tokenUnreadable")).isTrue();
    }

    @Test
    void theTelemetryNamesTheReportedModelLikeTheStatusPage() {
        TargetEntity known = target();
        known.setLastModel("0g1");
        TargetEntity unknown = target();
        unknown.setLastModel("XYZ");

        JsonObject named = TargetJson.target(known, "tok", 0, TargetStatus.of(null, 300, null, null, null, NOW))
                .build().getJsonObject("telemetry");
        JsonObject unnamed = TargetJson.target(unknown, "tok", 0, TargetStatus.of(null, 300, null, null, null, NOW))
                .build().getJsonObject("telemetry");
        JsonObject none = TargetJson.target(target(), "tok", 0, TargetStatus.of(null, 300, null, null, null, NOW))
                .build().getJsonObject("telemetry");

        assertThat(named.getString("model")).isEqualTo("0g1");
        assertThat(named.getString("modelName")).isEqualTo("Kindle Paperwhite 3");
        assertThat(unnamed.get("modelName")).isEqualTo(JsonValue.NULL);
        assertThat(none.get("modelName")).isEqualTo(JsonValue.NULL);
    }
}
