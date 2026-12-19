package dev.inkboard.core.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.microprofile.config.spi.ConfigSource;
import org.junit.jupiter.api.Test;

class BootstrapConfigTest {

    private record Source(String name, Map<String, String> values) implements ConfigSource {

        @Override
        public Set<String> getPropertyNames() {
            return values.keySet();
        }

        @Override
        public String getValue(String propertyName) {
            return values.get(propertyName);
        }

        @Override
        public String getName() {
            return name;
        }
    }

    @Test
    void theFirstSourceWithAValueWins() {
        assertThat(BootstrapConfig.firstNonBlank(List.of(
                new Source("system", Map.of("inkboard.data.dir", "/from/property")),
                new Source("env", Map.of("INKBOARD_DATA_DIR", "/from/env"))), "inkboard.data.dir"))
                .contains("/from/property");
    }

    @Test
    void anEmptyOrBlankValueDoesNotHideALowerSource() {
        for (String blank : List.of("", "   ", "\t")) {
            assertThat(BootstrapConfig.firstNonBlank(List.of(
                    new Source("system", Map.of("inkboard.data.dir", blank)),
                    new Source("env", Map.of("INKBOARD_DATA_DIR", "/from/env"))), "inkboard.data.dir"))
                    .as("system property '%s'", blank)
                    .contains("/from/env");
        }
    }

    @Test
    void emptyWhenNoSourceHasANonBlankValue() {
        assertThat(BootstrapConfig.firstNonBlank(List.of(
                new Source("system", Map.of("inkboard.data.dir", " ")),
                new Source("env", Map.of())), "inkboard.data.dir")).isEmpty();
        assertThat(BootstrapConfig.firstNonBlank(List.of(), "inkboard.data.dir")).isEmpty();
    }

    @Test
    void valuesAreTrimmed() {
        assertThat(BootstrapConfig.firstNonBlank(
                List.of(new Source("env", Map.of("INKBOARD_DATA_DIR", "  /x  "))), "inkboard.data.dir"))
                .contains("/x");
    }

    @Test
    void environmentNamesFollowTheMicroProfileRule() {
        assertThat(BootstrapConfig.environmentName("inkboard.data.dir")).isEqualTo("INKBOARD_DATA_DIR");
        assertThat(BootstrapConfig.environmentName("inkboard.admin.bootstrap.password"))
                .isEqualTo("INKBOARD_ADMIN_BOOTSTRAP_PASSWORD");
    }

    @Test
    void anEmptySystemPropertyDoesNotHideARealLowerSourceThroughMicroProfileConfig() {
        // real MicroProfile Config (SmallRye, as in TomEE): system properties are a source of their own
        System.setProperty("inkboard.test.blank", "");
        try {
            assertThat(BootstrapConfig.value("inkboard.test.blank")).isEmpty();
            System.setProperty("inkboard.test.blank", " value ");
            assertThat(BootstrapConfig.value("inkboard.test.blank")).contains("value");
        } finally {
            System.clearProperty("inkboard.test.blank");
        }
    }
}
