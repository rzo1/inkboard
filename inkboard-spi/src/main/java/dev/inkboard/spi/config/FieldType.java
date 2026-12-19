package dev.inkboard.spi.config;

/**
 * Kinds of fields of a widget configuration; each maps to one control of the generic config form.
 *
 * <p>The JSON form of the admin API (see {@link #wireName()}) follows the frontend contract:
 * {@code text | number | boolean | select | multi-select | person | multi-person}, with
 * {@code multiline}, {@code integer}, {@code allowShared} and {@code emptyMeans} as extra attributes.
 */
public enum FieldType {
    /** Single-line text; JSON string. Wire: {@code text}. */
    TEXT("text"),
    /** Multi-line text; JSON string. Wire: {@code text} with {@code multiline: true}. */
    TEXTAREA("text"),
    /** Whole number with optional bounds; JSON number. Wire: {@code number} with {@code integer: true}. */
    INTEGER("number"),
    /** Decimal number with optional bounds; JSON number. Wire: {@code number}. */
    NUMBER("number"),
    /** Checkbox; JSON true/false. Wire: {@code boolean}. */
    BOOLEAN("boolean"),
    /** One of the options; JSON string (the option value). Wire: {@code select}. */
    SELECT("select"),
    /** Any subset of the options; JSON array of strings (option values, no duplicates). Wire: {@code multi-select}. */
    MULTI_SELECT("multi-select"),
    /**
     * One person of the household; JSON string with the person id ({@code "2"}), or {@code null} for
     * "shared / household" if the field allows it ({@code allowShared}). Wire: {@code person}.
     * Whether the person exists is not checked here: a deleted person must not invalidate stored
     * configurations; widgets treat an unknown id as shared ({@code RenderContext.person}).
     */
    PERSON("person"),
    /**
     * Any set of persons; JSON array of person id strings without duplicates. What the empty array
     * means is the field's {@code emptyMeans} ({@code all} or {@code none}). Wire: {@code multi-person}.
     * Unknown ids are ignored by widgets, as for {@link #PERSON}.
     */
    PERSONS("multi-person");

    private final String wireName;

    FieldType(String wireName) {
        this.wireName = wireName;
    }

    /** The {@code type} value in the JSON description of a schema. */
    public String wireName() {
        return wireName;
    }
}
