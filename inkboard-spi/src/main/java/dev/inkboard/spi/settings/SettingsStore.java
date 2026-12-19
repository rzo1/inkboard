package dev.inkboard.spi.settings;

import java.util.Map;
import java.util.Optional;

/**
 * Key/value store for functional configuration that is edited in the web UI. Implemented by the
 * core; modules inject it and prefix their keys with {@code "<module id>."}.
 */
public interface SettingsStore {

    /** Longest allowed key. */
    int MAX_KEY_LENGTH = 190;

    Optional<String> get(String key);

    default String get(String key, String defaultValue) {
        return get(key).orElse(defaultValue);
    }

    /** Creates or replaces a value; {@code null} removes the key. */
    void put(String key, String value);

    void remove(String key);

    /** All settings whose key starts with {@code prefix}, ordered by key. Secrets stay encrypted. */
    Map<String, String> withPrefix(String prefix);

    /** Stores a value encrypted with the secret key of the installation. */
    void putSecret(String key, String plaintext);

    /** Reads a value stored with {@link #putSecret(String, String)}. */
    Optional<String> getSecret(String key);
}
