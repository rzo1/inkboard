package dev.inkboard.spi.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.spi.LocalizedText;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The person and multi-person field types, and lenient resolution of multi-selects. */
class PersonFieldsTest {

    private static final LocalizedText LABEL = LocalizedText.same("x");

    private static JsonObject json(String text) {
        return Json.createReader(new StringReader(text)).readObject();
    }

    private static final ConfigSchema SCHEMA = ConfigSchema.builder()
            .person("owner", LABEL, true)
            .person("assignee", LABEL, false)
            .persons("persons", LABEL, ConfigField.EmptyMeans.ALL)
            .multiSelect("calendars", LABEL, List.of(), List.of(ConfigOption.of("1", "A", "A"),
                    ConfigOption.of("2", "B", "B")))
            .build();

    @Test
    void wireDescriptionNamesTheTypesAndTheirOptions() {
        String schema = SCHEMA.toJson().toString();
        assertThat(schema).contains("\"type\":\"person\"", "\"allowShared\":true", "\"type\":\"multi-person\"",
                "\"emptyMeans\":\"all\"");
        assertThat(SCHEMA.defaults().get("owner")).isEqualTo(jakarta.json.JsonValue.NULL);
        assertThat(SCHEMA.defaults().getJsonArray("persons")).isEmpty();
    }

    @Test
    void personValuesAreIdStringsOrNullWhereSharedIsAllowed() {
        assertThat(SCHEMA.validate(json("{\"owner\":null,\"assignee\":\"2\",\"persons\":[\"1\",\"2\"]}"))).isEmpty();
        assertThat(SCHEMA.validate(json("{\"assignee\":null}"))).singleElement().asString().startsWith("assignee:");
        assertThat(SCHEMA.validate(json("{\"owner\":2}"))).singleElement().asString().startsWith("owner:");
        assertThat(SCHEMA.validate(json("{\"owner\":\"0\"}"))).hasSize(1);
        assertThat(SCHEMA.validate(json("{\"persons\":[\"1\",\"1\"]}"))).singleElement().asString()
                .contains("more than once");
        assertThat(SCHEMA.validate(json("{\"persons\":[1]}"))).hasSize(1);
        StringBuilder many = new StringBuilder("{\"persons\":[");
        for (int i = 1; i <= ConfigField.MAX_PERSONS + 1; i++) {
            many.append(i > 1 ? "," : "").append('"').append(i).append('"');
        }
        assertThat(SCHEMA.validate(json(many.append("]}").toString()))).hasSize(1);
    }

    @Test
    void personFlagsOnlyOnTheirTypes() {
        assertThatThrownBy(() -> new ConfigField("k", FieldType.TEXT, LABEL, null, Json.createValue(""), false,
                List.of(), null, null, 10, true, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ConfigField("k", FieldType.PERSONS, LABEL, null, Json.createArrayBuilder().build(),
                false, List.of(), null, null, 10, false, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aMultiPersonFieldMayAllowSharedAsOneMoreChoice() {
        ConfigSchema schema = ConfigSchema.builder()
                .persons("who", LABEL, ConfigField.EmptyMeans.ALL, true)
                .persons("plain", LABEL, ConfigField.EmptyMeans.ALL)
                .build();
        assertThat(schema.toJson().getJsonArray("fields").getJsonObject(0).getBoolean("allowShared")).isTrue();
        assertThat(schema.toJson().getJsonArray("fields").getJsonObject(1).containsKey("allowShared")).isFalse();
        assertThat(schema.validate(json("{\"who\":[\"shared\"]}"))).isEmpty();
        assertThat(schema.validate(json("{\"who\":[\"shared\",\"2\"]}"))).isEmpty();
        assertThat(schema.validate(json("{\"who\":[\"shared\",\"shared\"]}"))).singleElement().asString()
                .contains("more than once");
        assertThat(schema.validate(json("{\"plain\":[\"shared\"]}"))).singleElement().asString()
                .startsWith("plain:");
        assertThat(schema.resolve(json("{\"who\":[\"shared\"]}")).getJsonArray("who").getString(0))
                .isEqualTo(ConfigField.SHARED);
    }

    @Test
    void lenientResolutionKeepsTheStoredChoicesOfAMultiSelect() {
        JsonObject resolved = SCHEMA.resolve(json("{\"calendars\":[\"2\",\"9\",\"2\"],\"persons\":[\"5\"]}"));

        // "9" was deleted: it stays and matches nothing, instead of the selection turning into the default
        assertThat(resolved.getJsonArray("calendars")).hasSize(2);
        assertThat(resolved.getJsonArray("calendars").getString(0)).isEqualTo("2");
        assertThat(resolved.getJsonArray("calendars").getString(1)).isEqualTo("9");
        // persons are not options: an id of a deleted person stays (it simply matches nothing)
        assertThat(resolved.getJsonArray("persons").getString(0)).isEqualTo("5");
        assertThat(SCHEMA.resolve(json("{\"calendars\":\"2\"}")).getJsonArray("calendars")).isEmpty();
        // the strict check for saving still refuses unknown choices
        assertThat(SCHEMA.validate(json("{\"calendars\":[\"9\"]}"))).hasSize(1);
    }
}
