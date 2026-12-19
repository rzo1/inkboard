package dev.inkboard.spi.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.LocalizedText;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

class ConfigSchemaTest {

    private static final LocalizedText LABEL = LocalizedText.of("Etikett", "Label");

    private final ConfigSchema schema = ConfigSchema.builder()
            .text("title", LABEL, "Grüße")
            .integer("count", LABEL, 3, 1, 10)
            .number("factor", LABEL, 1.5, 0.0, 2.0)
            .bool("enabled", LABEL, true)
            .select("size", LABEL, "medium", List.of(ConfigOption.of("small", "klein", "small"),
                    ConfigOption.of("medium", "mittel", "medium")))
            .multiSelect("days", LABEL, List.of("mo"), List.of(ConfigOption.of("mo", "Mo", "Mon"),
                    ConfigOption.of("tu", "Di", "Tue")))
            .build();

    @Test
    void defaultsContainEveryField() {
        assertThat(schema.defaults().toString())
                .isEqualTo("{\"title\":\"Grüße\",\"count\":3,\"factor\":1.5,\"enabled\":true,\"size\":\"medium\","
                        + "\"days\":[\"mo\"]}");
    }

    @Test
    void aValidConfigHasNoProblems() {
        JsonObject config = Json.createObjectBuilder().add("title", "Küche").add("count", 10).add("factor", 0)
                .add("enabled", false).add("size", "small").add("days", Json.createArrayBuilder().add("tu").add("mo"))
                .build();

        assertThat(schema.validate(config)).isEmpty();
        assertThat(schema.validate(null)).isEmpty();
    }

    @Test
    void everyKindOfWrongValueIsReported() {
        JsonObject config = Json.createObjectBuilder()
                .add("title", "two\nlines").add("count", 11).add("factor", "x").add("enabled", "yes")
                .add("size", "huge").add("days", Json.createArrayBuilder().add("mo").add("mo")).add("extra", 1)
                .build();

        assertThat(schema.validate(config)).containsExactlyInAnyOrder(
                "extra: unknown field",
                "title: must be a single line",
                "count: must be at most 10",
                "factor: must be a number",
                "enabled: must be true or false",
                "size: must be one of [small, medium]",
                "days: contains 'mo' more than once");
        assertThat(schema.validate(Json.createObjectBuilder().add("count", 2.5).build()))
                .containsExactly("count: must be a whole number");
        assertThat(schema.validate(Json.createObjectBuilder().add("title", "x".repeat(201)).build()))
                .containsExactly("title: must have at most 200 characters");
    }

    @Test
    void resolveReplacesMissingAndInvalidValuesByTheirDefaults() {
        JsonObject resolved = schema.resolve(Json.createObjectBuilder().add("count", 99).add("size", "small")
                .add("removed", "old").build());

        assertThat(resolved.getInt("count")).isEqualTo(3);
        assertThat(resolved.getString("size")).isEqualTo("small");
        assertThat(resolved.getString("title")).isEqualTo("Grüße");
        assertThat(resolved).doesNotContainKey("removed");
    }

    @Test
    void inconsistentFieldsAreRejectedAtDefinitionTime() {
        assertThatThrownBy(() -> ConfigSchema.builder().select("s", LABEL, "a", List.of()).build())
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("needs options");
        assertThatThrownBy(() -> ConfigSchema.builder().integer("n", LABEL, 1, 5, 1).build())
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("min > max");
        assertThatThrownBy(() -> ConfigSchema.builder().text("Bad Key", LABEL, "").build())
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Invalid field key");
        assertThatThrownBy(() -> ConfigSchema.builder().text("a", LABEL, "").text("a", LABEL, "").build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ConfigSchema.builder().integer("n", LABEL, 20, 1, 10).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theJsonDescriptionCarriesTypesLabelsAndOptionsForTheEditor() {
        String json = schema.toJson().toString();

        assertThat(json).startsWith("{\"fields\":[").contains("\"key\":\"size\"", "\"type\":\"select\"",
                "\"de\":\"Etikett\"", "\"en\":\"Label\"", "\"value\":\"small\"", "\"type\":\"multi-select\"",
                "\"type\":\"boolean\"", "\"default\":\"medium\"");
        assertThat(json).contains("\"key\":\"count\",\"type\":\"number\"").contains("\"integer\":true")
                .contains("\"multiline\":false");
        assertThat(ConfigSchema.builder().textarea("notes", LABEL, "").build().toJson().toString())
                .contains("\"type\":\"text\"", "\"multiline\":true");
    }

    @Test
    void fieldTypesAreAnOpenSetForLaterMilestones() {
        // person fields (M5) will be new enum constants; validation of unknown types must fail loudly
        assertThat(FieldType.values()).contains(FieldType.TEXT, FieldType.SELECT, FieldType.MULTI_SELECT);
    }

    @Test
    void aSelectWithOptionsFromDataKeepsAStaleValueForRenderingButNotForSaving() {
        ConfigSchema albums = ConfigSchema.builder()
                .field(new ConfigField("album", FieldType.SELECT, LABEL, null, Json.createValue(""), false,
                        List.of(ConfigOption.of("", "alle", "all"), ConfigOption.of("urlaub", "Urlaub", "Urlaub")),
                        null, null, ConfigField.DEFAULT_TEXT_LENGTH).withStaleValuesKept())
                .select("size", LABEL, "medium", List.of(ConfigOption.of("small", "klein", "small"),
                        ConfigOption.of("medium", "mittel", "medium")))
                .build();
        JsonObject stored = Json.createObjectBuilder().add("album", "weihnachten").add("size", "huge").build();

        // the album was deleted meanwhile: it stays (and matches nothing) instead of turning into "all"
        assertThat(albums.resolve(stored).getString("album")).isEqualTo("weihnachten");
        // an ordinary select still falls back to its default
        assertThat(albums.resolve(stored).getString("size")).isEqualTo("medium");
        // saving still requires one of the options
        assertThat(albums.validate(stored)).anyMatch(problem -> problem.contains("album"));
        // not a string, or too long: the default
        assertThat(albums.resolve(Json.createObjectBuilder().add("album", 3).build()).getString("album")).isEmpty();
        assertThat(albums.resolve(Json.createObjectBuilder().add("album", "x".repeat(201)).build())
                .getString("album")).isEmpty();
        assertThatThrownBy(() -> ConfigSchema.builder().field(new ConfigField("t", FieldType.TEXT, LABEL, null,
                Json.createValue(""), false, List.of(), null, null, 10).withStaleValuesKept()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
