package dev.inkboard.core.target;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.render.FooterSettings;
import dev.inkboard.core.web.ApiException;
import jakarta.json.Json;
import org.junit.jupiter.api.Test;

class TargetDataTest {

    @Test
    void defaultsAreAPaperwhiteInPortraitWithTheFooterOn() {
        TargetData data = TargetData.defaults("Küche");

        assertThat(data.width()).isEqualTo(1072);
        assertThat(data.height()).isEqualTo(1448);
        assertThat(data.rotation()).isZero();
        assertThat(data.grayLevels()).isEqualTo(16);
        assertThat(data.locale()).isEqualTo("de-DE");
        assertThat(data.timezone()).isEqualTo("Europe/Berlin");
        // M9 battery review: every 30 minutes, quiet 23:00-05:00
        assertThat(data.refreshSeconds()).isEqualTo(1800);
        assertThat(data.quietHours()).isEqualTo(new QuietHours(23 * 60, 5 * 60));
        assertThat(data.footer()).isEqualTo(FooterSettings.DEFAULT);
        assertThat(data.problems()).isEmpty();
    }

    @Test
    void mergeChangesOnlyTheGivenFields() {
        TargetData merged = TargetData.merge(TargetData.defaults("Küche"), Json.createObjectBuilder()
                .add("name", "  Flur ").add("rotation", 90).add("locale", "en-GB").add("footerCorner", "top-left")
                .add("footerBattery", true).add("latitude", 48.78).add("longitude", 9.18).build());

        assertThat(merged.name()).isEqualTo("Flur");
        assertThat(merged.rotation()).isEqualTo(90);
        assertThat(merged.width()).isEqualTo(1072);
        assertThat(merged.footer()).isEqualTo(new FooterSettings(true, FooterSettings.Corner.TOP_LEFT, true));
        assertThat(merged.latitude()).isEqualTo(48.78);
    }

    @Test
    void everyInvalidFieldIsReported() {
        assertThatThrownBy(() -> TargetData.merge(TargetData.defaults("x"), Json.createObjectBuilder()
                .add("name", "a\u0007b").add("width", 50).add("height", 5000).add("rotation", 45).add("grayLevels", 1)
                .add("locale", "fr-FR").add("timezone", "Mars/Olympus").add("latitude", 91)
                .add("refreshSeconds", 10).add("footerCorner", "middle").build()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status()).isEqualTo(400);
                    assertThat(String.join("\n", e.details())).contains("name:", "width:", "height:", "rotation:",
                            "grayLevels:", "locale:", "timezone:", "latitude, longitude: only together",
                            "refreshSeconds:", "footerCorner:");
                });
    }

    @Test
    void localesAndZonesAreParsedStrictly() {
        assertThat(TargetData.parseLocale("en-GB").getLanguage()).isEqualTo("en");
        assertThat(TargetData.parseLocale("de")).isNotNull();
        assertThat(TargetData.parseLocale("fr-FR")).isNull();
        assertThat(TargetData.parseLocale("not a locale")).isNull();
        assertThat(TargetData.parseZone("Europe/Berlin")).isNotNull();
        assertThat(TargetData.parseZone("Mars/Olympus")).isNull();
        assertThat(TargetData.parseZone(null)).isNull();
    }

    @Test
    void quietHoursAreSetClearedAndValidated() {
        TargetData base = TargetData.defaults("x");
        TargetData changed = TargetData.merge(base, Json.createObjectBuilder()
                .add("quietHours", Json.createObjectBuilder().add("start", "22:30").add("end", "06:15")).build());
        assertThat(changed.quietHours()).isEqualTo(new QuietHours(22 * 60 + 30, 6 * 60 + 15));
        assertThat(TargetData.merge(changed, Json.createObjectBuilder().add("name", "y").build()).quietHours())
                .as("absent: unchanged").isEqualTo(changed.quietHours());
        assertThat(TargetData.merge(changed, Json.createObjectBuilder().addNull("quietHours").build()).quietHours())
                .as("null: none").isNull();
        for (jakarta.json.JsonObjectBuilder bad : java.util.List.of(
                Json.createObjectBuilder().add("start", "23:00").add("end", "23:00"),
                Json.createObjectBuilder().add("start", "24:00").add("end", "05:00"),
                Json.createObjectBuilder().add("start", "7:00").add("end", "05:00"),
                Json.createObjectBuilder().add("start", "23:00"),
                Json.createObjectBuilder().add("start", "02:00").add("end", "23:00"))) {
            assertThatThrownBy(() -> TargetData.merge(base, Json.createObjectBuilder().add("quietHours", bad).build()))
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.status()).isEqualTo(400);
                        assertThat(String.join("\n", e.details())).startsWith("quietHours:");
                    });
        }
        assertThatThrownBy(() -> TargetData.merge(base, Json.createObjectBuilder().add("quietHours", "23-05").build()))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void quietHoursContainTheirStartButNotTheirEnd() {
        QuietHours night = new QuietHours(23 * 60, 5 * 60);
        assertThat(night.contains(23 * 60)).isTrue();
        assertThat(night.contains(0)).isTrue();
        assertThat(night.contains(5 * 60 - 1)).isTrue();
        assertThat(night.contains(5 * 60)).isFalse();
        assertThat(night.contains(22 * 60 + 59)).isFalse();
        assertThat(night.minutes()).isEqualTo(360);
        QuietHours day = new QuietHours(13 * 60, 15 * 60);
        assertThat(day.contains(14 * 60)).isTrue();
        assertThat(day.contains(16 * 60)).isFalse();
        assertThat(night).hasToString("23:00-05:00");
    }
}
