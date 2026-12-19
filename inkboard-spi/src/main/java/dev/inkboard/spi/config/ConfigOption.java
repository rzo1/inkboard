package dev.inkboard.spi.config;

import dev.inkboard.spi.LocalizedText;
import java.util.Objects;

/**
 * One choice of a {@link FieldType#SELECT} or {@link FieldType#MULTI_SELECT} field.
 *
 * @param value stored in the configuration
 * @param label shown in the form
 */
public record ConfigOption(String value, LocalizedText label) {

    public ConfigOption {
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(label, "label");
    }

    public static ConfigOption of(String value, String german, String english) {
        return new ConfigOption(value, LocalizedText.of(german, english));
    }
}
