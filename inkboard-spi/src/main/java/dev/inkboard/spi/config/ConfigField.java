package dev.inkboard.spi.config;

import dev.inkboard.spi.LocalizedText;
import dev.inkboard.spi.person.PersonRef;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One field of a widget configuration.
 *
 * @param key          name of the field in the configuration JSON
 * @param type         kind of value and form control
 * @param label        label in the form
 * @param help         optional explanation below the control, or {@code null}
 * @param defaultValue value of a new widget and replacement for a missing or invalid stored value
 * @param required     text fields only: must not be blank
 * @param options      choices of SELECT and MULTI_SELECT fields, otherwise empty
 * @param min          smallest allowed number, or {@code null}
 * @param max          largest allowed number, or {@code null}
 * @param maxLength    longest allowed text
 * @param allowShared  PERSON fields: {@code null} ("shared / household") is a valid value; PERSONS fields: the
 *                     selection may contain {@link #SHARED} ("shared / household" as one more choice)
 * @param emptyMeans   PERSONS fields only: what an empty selection means, otherwise {@code null}
 * @param keepsStale   SELECT fields only: the options come from data (for example albums) and a stored value that
 *                     is no longer among them is kept for rendering, see {@link #resolved}
 */
public record ConfigField(String key, FieldType type, LocalizedText label, LocalizedText help,
        JsonValue defaultValue, boolean required, List<ConfigOption> options, BigDecimal min, BigDecimal max,
        int maxLength, boolean allowShared, EmptyMeans emptyMeans, boolean keepsStale) {

    /** What an empty {@link FieldType#PERSONS} selection means. */
    public enum EmptyMeans {
        /** No person selected = every person (for example "show the items of all persons"). */
        ALL,
        /** No person selected = nobody. */
        NONE;

        public String wireName() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * The "shared / household" choice in a {@link FieldType#PERSONS} value of a field that allows it
     * ({@code allowShared}): {@code ["shared"]} selects only the household's shared items.
     */
    public static final String SHARED = "shared";

    /** Most persons a PERSONS value may list. */
    public static final int MAX_PERSONS = 50;

    /** Default limit of TEXT fields. */
    public static final int DEFAULT_TEXT_LENGTH = 200;
    /** Default limit of TEXTAREA fields. */
    public static final int DEFAULT_TEXTAREA_LENGTH = 4000;

    private static final Pattern KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,63}");

    /** A field of a type without person attributes (all types except PERSON and PERSONS). */
    public ConfigField(String key, FieldType type, LocalizedText label, LocalizedText help,
            JsonValue defaultValue, boolean required, List<ConfigOption> options, BigDecimal min, BigDecimal max,
            int maxLength) {
        this(key, type, label, help, defaultValue, required, options, min, max, maxLength, false,
                type == FieldType.PERSONS ? EmptyMeans.ALL : null);
    }

    /** A field without {@code keepsStale}. */
    public ConfigField(String key, FieldType type, LocalizedText label, LocalizedText help,
            JsonValue defaultValue, boolean required, List<ConfigOption> options, BigDecimal min, BigDecimal max,
            int maxLength, boolean allowShared, EmptyMeans emptyMeans) {
        this(key, type, label, help, defaultValue, required, options, min, max, maxLength, allowShared, emptyMeans,
                false);
    }

    public ConfigField {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(defaultValue, "defaultValue");
        options = List.copyOf(options);
        if (!KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("Invalid field key '" + key + "'");
        }
        boolean choice = type == FieldType.SELECT || type == FieldType.MULTI_SELECT;
        if (type == FieldType.SELECT && options.isEmpty()) {
            throw new IllegalArgumentException("Field '" + key + "': a SELECT field needs options");
        }
        if (!choice && !options.isEmpty()) {
            throw new IllegalArgumentException("Field '" + key + "': only SELECT and MULTI_SELECT have options");
        }
        if (new HashSet<>(options.stream().map(ConfigOption::value).toList()).size() != options.size()) {
            throw new IllegalArgumentException("Field '" + key + "': duplicate option values");
        }
        if (min != null && max != null && min.compareTo(max) > 0) {
            throw new IllegalArgumentException("Field '" + key + "': min > max");
        }
        if (maxLength < 1) {
            throw new IllegalArgumentException("Field '" + key + "': maxLength must be positive");
        }
        if (allowShared && type != FieldType.PERSON && type != FieldType.PERSONS) {
            throw new IllegalArgumentException("Field '" + key + "': only PERSON and PERSONS fields have allowShared");
        }
        if ((type == FieldType.PERSONS) != (emptyMeans != null)) {
            throw new IllegalArgumentException("Field '" + key + "': emptyMeans is required for PERSONS and only there");
        }
        if (keepsStale && type != FieldType.SELECT) {
            throw new IllegalArgumentException("Field '" + key + "': only SELECT fields have keepsStale");
        }
    }

    /** Checks the default against the field's own rules; called by the schema builder. */
    ConfigField checked() {
        boolean blankOptionalText = !required && (type == FieldType.TEXT || type == FieldType.TEXTAREA)
                && defaultValue instanceof JsonString text && text.getString().isEmpty();
        // a person field without "shared" has no sensible default: the editor asks for a person
        boolean unsetRequiredPerson = type == FieldType.PERSON && !allowShared && defaultValue == JsonValue.NULL;
        Optional<String> problem = blankOptionalText || unsetRequiredPerson ? Optional.empty() : problem(defaultValue);
        if (problem.isPresent()) {
            throw new IllegalArgumentException("Field '" + key + "' has an invalid default: " + problem.get());
        }
        return this;
    }

    public ConfigField withHelp(LocalizedText text) {
        return new ConfigField(key, type, label, text, defaultValue, required, options, min, max, maxLength,
                allowShared, emptyMeans, keepsStale);
    }

    public ConfigField withRequired(boolean value) {
        return new ConfigField(key, type, label, help, defaultValue, value, options, min, max, maxLength,
                allowShared, emptyMeans, keepsStale);
    }

    /**
     * A SELECT whose options come from data (albums, photos, ...): {@link ConfigSchema#resolve} keeps a stored value
     * that is no longer an option, so the widget sees the value it was configured with (and matches nothing)
     * instead of the default, which usually means "all". Saving still requires one of the options.
     */
    public ConfigField withStaleValuesKept() {
        return new ConfigField(key, type, label, help, defaultValue, required, options, min, max, maxLength,
                allowShared, emptyMeans, true);
    }

    public ConfigField withMaxLength(int value) {
        return new ConfigField(key, type, label, help, defaultValue, required, options, min, max, value,
                allowShared, emptyMeans, keepsStale);
    }

    /**
     * Checks a value against this field.
     *
     * @return a description of what is wrong (English, for API error messages), or empty if valid
     */
    public Optional<String> problem(JsonValue value) {
        if (type == FieldType.PERSON && value == JsonValue.NULL) {
            return allowShared ? Optional.empty() : Optional.of("a person is required");
        }
        if (value == null || value == JsonValue.NULL) {
            return Optional.of("missing");
        }
        switch (type) {
            case TEXT, TEXTAREA -> {
                if (!(value instanceof JsonString text)) {
                    return Optional.of("must be a string");
                }
                String string = text.getString();
                if (string.length() > maxLength) {
                    return Optional.of("must have at most " + maxLength + " characters");
                }
                if (required && string.isBlank()) {
                    return Optional.of("must not be blank");
                }
                if (type == FieldType.TEXT && (string.indexOf('\n') >= 0 || string.indexOf('\r') >= 0)) {
                    return Optional.of("must be a single line");
                }
            }
            case INTEGER, NUMBER -> {
                if (!(value instanceof JsonNumber number)) {
                    return Optional.of("must be a number");
                }
                BigDecimal decimal = number.bigDecimalValue();
                if (type == FieldType.INTEGER) {
                    try {
                        decimal.intValueExact();
                    } catch (ArithmeticException e) {
                        return Optional.of("must be a whole number");
                    }
                }
                if (min != null && decimal.compareTo(min) < 0) {
                    return Optional.of("must be at least " + min.toPlainString());
                }
                if (max != null && decimal.compareTo(max) > 0) {
                    return Optional.of("must be at most " + max.toPlainString());
                }
                if (decimal.abs().compareTo(BigDecimal.valueOf(1_000_000_000_000L)) > 0) {
                    return Optional.of("is out of range");
                }
            }
            case BOOLEAN -> {
                if (value != JsonValue.TRUE && value != JsonValue.FALSE) {
                    return Optional.of("must be true or false");
                }
            }
            case SELECT -> {
                if (!(value instanceof JsonString text) || !hasOption(text.getString())) {
                    return Optional.of("must be one of " + options.stream().map(ConfigOption::value).toList());
                }
            }
            case MULTI_SELECT -> {
                if (!(value instanceof JsonArray array)) {
                    return Optional.of("must be an array of strings");
                }
                Set<String> seen = new HashSet<>();
                for (JsonValue element : array) {
                    if (!(element instanceof JsonString text) || !hasOption(text.getString())) {
                        return Optional.of("may only contain "
                                + options.stream().map(ConfigOption::value).toList());
                    }
                    if (!seen.add(text.getString())) {
                        return Optional.of("contains '" + text.getString() + "' more than once");
                    }
                }
            }
            case PERSON -> {
                if (!(value instanceof JsonString text) || !PersonRef.isValidId(text.getString())) {
                    return Optional.of("must be a person id" + (allowShared ? " or null" : ""));
                }
            }
            case PERSONS -> {
                if (!(value instanceof JsonArray array)) {
                    return Optional.of("must be an array of person ids");
                }
                if (array.size() > MAX_PERSONS) {
                    return Optional.of("may list at most " + MAX_PERSONS + " persons");
                }
                Set<String> seen = new HashSet<>();
                for (JsonValue element : array) {
                    if (!(element instanceof JsonString text) || !(PersonRef.isValidId(text.getString())
                            || allowShared && SHARED.equals(text.getString()))) {
                        return Optional.of("may only contain person ids" + (allowShared ? " or \"shared\"" : ""));
                    }
                    if (!seen.add(text.getString())) {
                        return Optional.of("contains '" + text.getString() + "' more than once");
                    }
                }
            }
            default -> throw new IllegalStateException("Unknown field type " + type);
        }
        return Optional.empty();
    }

    /** Most choices a stored multi-select keeps when it is resolved leniently. */
    static final int MAX_LENIENT_CHOICES = 100;

    /**
     * The stored value for rendering ({@link ConfigSchema#resolve}): valid values as they are, invalid ones
     * replaced by the default. A MULTI_SELECT keeps every stored choice (strings, without repetitions), also
     * choices whose option no longer exists: options may come from the database (calendars), and a widget
     * configured for a deleted calendar must match nothing ("no match") instead of falling back to the
     * default, which usually means "all". The strict {@link #problem} for saving still refuses them. A SELECT
     * with {@link #keepsStale} likewise keeps any stored single-line string of at most {@code maxLength} characters.
     */
    JsonValue resolved(JsonValue value) {
        if (value == null) {
            return defaultValue;
        }
        if (keepsStale && value instanceof JsonString text && text.getString().length() <= maxLength
                && text.getString().indexOf('\n') < 0 && text.getString().indexOf('\r') < 0) {
            return value;
        }
        if (type != FieldType.MULTI_SELECT) {
            return problem(value).isEmpty() ? value : defaultValue;
        }
        if (!(value instanceof JsonArray array)) {
            return defaultValue;
        }
        JsonArrayBuilder kept = Json.createArrayBuilder();
        Set<String> seen = new HashSet<>();
        for (JsonValue element : array) {
            if (element instanceof JsonString text && text.getString().length() <= 200
                    && seen.size() < MAX_LENIENT_CHOICES && seen.add(text.getString())) {
                kept.add(text);
            }
        }
        return kept.build();
    }

    private boolean hasOption(String value) {
        return options.stream().anyMatch(option -> option.value().equals(value));
    }

    /** Description of the field for the config form of the editor. */
    public JsonObject toJson() {
        JsonObjectBuilder json = Json.createObjectBuilder()
                .add("key", key)
                .add("type", type.wireName())
                .add("label", label.toJson())
                .add("default", defaultValue)
                .add("required", required);
        if (help != null) {
            json.add("help", help.toJson());
        }
        if (type == FieldType.SELECT || type == FieldType.MULTI_SELECT) {
            JsonArrayBuilder array = Json.createArrayBuilder();
            for (ConfigOption option : options) {
                array.add(Json.createObjectBuilder().add("value", option.value()).add("label", option.label().toJson()));
            }
            json.add("options", array);
        }
        if (type == FieldType.INTEGER || type == FieldType.NUMBER) {
            if (min != null) {
                json.add("min", min);
            }
            if (max != null) {
                json.add("max", max);
            }
        }
        if (type == FieldType.INTEGER) {
            json.add("integer", true).add("step", 1);
        }
        if (type == FieldType.TEXT || type == FieldType.TEXTAREA) {
            json.add("maxLength", maxLength).add("multiline", type == FieldType.TEXTAREA);
        }
        if (type == FieldType.PERSON) {
            json.add("allowShared", allowShared);
        }
        if (type == FieldType.PERSONS) {
            json.add("emptyMeans", emptyMeans.wireName()).add("maxItems", MAX_PERSONS);
            if (allowShared) {
                json.add("allowShared", true);
            }
        }
        return json.build();
    }
}
