package dev.inkboard.core.status;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.spi.LocalizedText;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** The "next fetch" of the status page in the in-memory registry. */
class DataSourceStatusRegistryTest {

    private static final Instant T0 = Instant.parse("2026-12-19T06:00:00Z");
    private static final LocalizedText LABEL = LocalizedText.of("Kalender", "Calendar");

    @Test
    void theNextAttemptOnlyUpdatesAnExistingSourceAndSurvivesItsOutcomes() {
        DataSourceStatusRegistry registry = new DataSourceStatusRegistry();
        registry.recordNextAttempt("calendar.sub-1", T0);
        assertThat(registry.entries()).as("no entry from a next attempt alone").isEmpty();

        registry.recordSuccess("calendar.sub-1", LABEL, T0);
        assertThat(registry.entries().getFirst().nextAttempt()).isNull();
        registry.recordNextAttempt("calendar.sub-1", T0.plusSeconds(1800));
        assertThat(registry.entries().getFirst().nextAttempt()).isEqualTo(T0.plusSeconds(1800));

        registry.recordFailure("calendar.sub-1", LABEL, T0.plusSeconds(1800), "timeout");
        registry.recordFailure("calendar.sub-1", LABEL, T0.plusSeconds(1800), LocalizedText.of("weg", "gone"), "x");
        registry.recordSuccess("calendar.sub-1", LABEL, T0.plusSeconds(3600));
        DataSourceStatusRegistry.Entry entry = registry.entries().getFirst();
        assertThat(entry.nextAttempt()).as("kept until the module reports a new one").isEqualTo(T0.plusSeconds(1800));
        assertThat(entry.lastError()).isEqualTo("x");
        assertThat(entry.lastSuccess()).isEqualTo(T0.plusSeconds(3600));

        registry.recordNextAttempt("calendar.sub-1", null);
        assertThat(registry.entries().getFirst().nextAttempt()).as("null: on demand").isNull();

        registry.remove("calendar.sub-1");
        registry.recordNextAttempt("calendar.sub-1", T0);
        assertThat(registry.entries()).as("a late report does not bring a removed source back").isEmpty();
    }
}
