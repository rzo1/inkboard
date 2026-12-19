package dev.inkboard.spi.config;

import dev.inkboard.spi.LocalizedText;
import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The configuration of a widget type: an ordered list of typed fields with localized labels and
 * defaults. It drives the generic config form of the layout editor ({@link #toJson()}), validates
 * what the editor saves ({@link #validate(JsonObject)}) and completes stored configurations before
 * rendering ({@link #resolve(JsonObject)}).
 */
public final class ConfigSchema {

    /** A widget without configuration. */
    public static final ConfigSchema EMPTY = new ConfigSchema(List.of());

    private final List<ConfigField> fields;

    private ConfigSchema(List<ConfigField> fields) {
        this.fields = List.copyOf(fields);
    }

    public static Builder builder() {
        return new Builder();
    }

    public List<ConfigField> fields() {
        return fields;
    }

    public Optional<ConfigField> field(String key) {
        return fields.stream().filter(field -> field.key().equals(key)).findFirst();
    }

    /** The configuration of a new widget: every field with its default. */
    public JsonObject defaults() {
        JsonObjectBuilder json = Json.createObjectBuilder();
        for (ConfigField field : fields) {
            json.add(field.key(), field.defaultValue());
        }
        return json.build();
    }

    /**
     * Strict check of a configuration that is about to be saved.
     *
     * @return problems as {@code "<key>: <what is wrong>"}; empty if the configuration is valid.
     *         Missing fields are allowed (they get their default), unknown fields are not.
     */
    public List<String> validate(JsonObject config) {
        List<String> problems = new ArrayList<>();
        if (config == null) {
            return problems;
        }
        for (String key : config.keySet()) {
            if (field(key).isEmpty()) {
                problems.add(key + ": unknown field");
            }
        }
        for (ConfigField field : fields) {
            if (config.containsKey(field.key())) {
                field.problem(config.get(field.key())).ifPresent(problem -> problems.add(field.key() + ": " + problem));
            }
        }
        return problems;
    }

    /**
     * Lenient completion of a stored configuration for rendering: every field of the schema is
     * present afterwards, with the stored value if that is valid and the default otherwise;
     * unknown fields are dropped. A multi-select keeps its stored choices, also those whose option was
     * deleted meanwhile (they match nothing; the selection does not turn into the default). Never fails,
     * also not for {@code null}.
     */
    public JsonObject resolve(JsonObject stored) {
        JsonObjectBuilder json = Json.createObjectBuilder();
        for (ConfigField field : fields) {
            json.add(field.key(), field.resolved(stored == null ? null : stored.get(field.key())));
        }
        return json.build();
    }

    /** {@code {"fields": [...]}} for the config form of the editor. */
    public JsonObject toJson() {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (ConfigField field : fields) {
            array.add(field.toJson());
        }
        return Json.createObjectBuilder().add("fields", array).build();
    }

    /** Fluent construction; field keys must be unique, defaults must be valid. */
    public static final class Builder {

        private final List<ConfigField> fields = new ArrayList<>();
        private final Set<String> keys = new HashSet<>();

        private Builder() {
        }

        /** Adds any field, for example one with a help text. */
        public Builder field(ConfigField field) {
            if (!keys.add(field.key())) {
                throw new IllegalArgumentException("Duplicate field key '" + field.key() + "'");
            }
            fields.add(field.checked());
            return this;
        }

        public Builder text(String key, LocalizedText label, String defaultValue) {
            return field(new ConfigField(key, FieldType.TEXT, label, null, Json.createValue(defaultValue), false,
                    List.of(), null, null, ConfigField.DEFAULT_TEXT_LENGTH));
        }

        public Builder textarea(String key, LocalizedText label, String defaultValue) {
            return field(new ConfigField(key, FieldType.TEXTAREA, label, null, Json.createValue(defaultValue), false,
                    List.of(), null, null, ConfigField.DEFAULT_TEXTAREA_LENGTH));
        }

        public Builder integer(String key, LocalizedText label, int defaultValue, int min, int max) {
            return field(new ConfigField(key, FieldType.INTEGER, label, null, Json.createValue(defaultValue), false,
                    List.of(), BigDecimal.valueOf(min), BigDecimal.valueOf(max), ConfigField.DEFAULT_TEXT_LENGTH));
        }

        public Builder number(String key, LocalizedText label, double defaultValue, Double min, Double max) {
            return field(new ConfigField(key, FieldType.NUMBER, label, null,
                    Json.createValue(BigDecimal.valueOf(defaultValue)), false, List.of(),
                    min == null ? null : BigDecimal.valueOf(min), max == null ? null : BigDecimal.valueOf(max),
                    ConfigField.DEFAULT_TEXT_LENGTH));
        }

        public Builder bool(String key, LocalizedText label, boolean defaultValue) {
            return field(new ConfigField(key, FieldType.BOOLEAN, label, null,
                    defaultValue ? JsonValue.TRUE : JsonValue.FALSE, false, List.of(), null, null,
                    ConfigField.DEFAULT_TEXT_LENGTH));
        }

        public Builder select(String key, LocalizedText label, String defaultValue, List<ConfigOption> options) {
            return field(new ConfigField(key, FieldType.SELECT, label, null, Json.createValue(defaultValue), false,
                    options, null, null, ConfigField.DEFAULT_TEXT_LENGTH));
        }

        /** The options may be empty (for example no calendar configured yet). */
        public Builder multiSelect(String key, LocalizedText label, List<String> defaultValues,
                List<ConfigOption> options) {
            JsonArrayBuilder defaults = Json.createArrayBuilder();
            defaultValues.forEach(defaults::add);
            return field(new ConfigField(key, FieldType.MULTI_SELECT, label, null, defaults.build(), false,
                    options, null, null, ConfigField.DEFAULT_TEXT_LENGTH));
        }

        /**
         * One person; the default is {@code null} ("shared / household") if {@code allowShared}, which
         * a field without {@code allowShared} cannot have, so such a field needs a stored value.
         */
        public Builder person(String key, LocalizedText label, boolean allowShared) {
            return field(new ConfigField(key, FieldType.PERSON, label, null, JsonValue.NULL, !allowShared, List.of(),
                    null, null, ConfigField.DEFAULT_TEXT_LENGTH, allowShared, null));
        }

        /** Any set of persons; the default is the empty selection, which means {@code emptyMeans}. */
        public Builder persons(String key, LocalizedText label, ConfigField.EmptyMeans emptyMeans) {
            return persons(key, label, emptyMeans, false);
        }

        /**
         * Any set of persons; with {@code allowShared} the selection may also contain {@link ConfigField#SHARED}
         * ("shared / household" as one more choice in the editor).
         */
        public Builder persons(String key, LocalizedText label, ConfigField.EmptyMeans emptyMeans,
                boolean allowShared) {
            return field(new ConfigField(key, FieldType.PERSONS, label, null, JsonValue.EMPTY_JSON_ARRAY, false,
                    List.of(), null, null, ConfigField.DEFAULT_TEXT_LENGTH, allowShared, emptyMeans));
        }

        public ConfigSchema build() {
            return new ConfigSchema(fields);
        }
    }
}
