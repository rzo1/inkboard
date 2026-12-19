package dev.inkboard.core.config;

import java.util.Locale;
import java.util.Optional;
import org.eclipse.microprofile.config.ConfigProvider;
import org.eclipse.microprofile.config.spi.ConfigSource;

/**
 * Reads the few bootstrap values Inkboard takes from MicroProfile Config (data directory, bootstrap
 * admin password).
 *
 * <p>Unlike {@code Config.getOptionalValue}, a <em>blank</em> value counts as "not set at that
 * level": {@code -Dinkboard.data.dir=} (empty system property) does not hide the environment
 * variable {@code INKBOARD_DATA_DIR}. The config sources are asked one by one, highest ordinal
 * first (system properties, then environment variables, then anything else), and the first
 * non-blank value wins.
 */
public final class BootstrapConfig {

    private BootstrapConfig() {
    }

    /** The trimmed value of {@code property}, or empty if no config source has a non-blank value. */
    public static Optional<String> value(String property) {
        return firstNonBlank(ConfigProvider.getConfig().getConfigSources(), property);
    }

    /**
     * @param sources config sources in descending ordinal order, as {@code Config.getConfigSources()}
     *                returns them
     */
    static Optional<String> firstNonBlank(Iterable<ConfigSource> sources, String property) {
        String environmentName = environmentName(property);
        for (ConfigSource source : sources) {
            for (String name : new String[] {property, environmentName}) {
                String value = source.getValue(name);
                if (value != null && !value.isBlank()) {
                    return Optional.of(value.trim());
                }
            }
        }
        return Optional.empty();
    }

    /** MicroProfile Config's environment variable mapping: {@code inkboard.data.dir -> INKBOARD_DATA_DIR}. */
    public static String environmentName(String property) {
        return property.replaceAll("[^A-Za-z0-9]", "_").toUpperCase(Locale.ROOT);
    }
}
