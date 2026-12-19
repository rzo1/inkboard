package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.target.BatterySampleEntity;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.TestClock;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Requirement: "a short history (e.g. last 7 days of battery for a trend)"; the API documents
 * {@code GET /api/admin/targets/{id}/battery-history} as "battery samples of the last 7 days".
 * {@code TargetService.purgeBatteryHistory} only runs when a <em>new</em> sample is stored. A device
 * that goes offline, or a fetch script that stops sending {@code battery}, leaves its old samples in
 * the table forever, and {@code batteryHistory} returns them all (no time filter): the trend shows
 * a month-old level as if it were this week's.
 *
 * <p>Expected: the history never contains samples older than 7 days, whether or not the device
 * still reports a battery level.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class BatteryHistoryAdversaryComponentTest extends ComponentTestBase {

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private SecretCipher cipher;

    /**
     * {@code ComponentTestBase} sets the data directory property once in a static initializer, but
     * {@code DataDirSemicolonTest} clears it after each of its tests (same surefire JVM). Depending on
     * the class order, a component test then starts against {@code /data}. Set it again right before
     * the application is deployed (ApplicationComposer calls the inherited configuration method).
     */
    @Override
    public java.util.Properties configuration() {
        System.setProperty(dev.inkboard.core.config.DataDir.PROPERTY, DATA_DIR.toString());
        System.setProperty(dev.inkboard.core.auth.AdminBootstrap.PROPERTY, BOOTSTRAP_PASSWORD);
        return super.configuration();
    }

    @AfterEach
    void resetClock() {
        TestClock.reset();
    }

    @Test
    void theBatteryHistoryNeverReturnsSamplesOlderThanSevenDays() {
        TestClock.reset();
        String token = kindle.newToken();
        String targetId = targets.createTarget(TargetData.defaults("Flur"), cipher.encrypt(token)).getId();
        try {
            assertThat(kindle.fetch(targetId, token, Telemetry.parse("77", "0", null, null, null, null, null), null))
                    .isPresent();
            assertThat(targets.batteryHistory(targetId)).hasSize(1);

            // a month later the device still fetches, but its script no longer reports the battery
            TestClock.advance(Duration.ofDays(30));
            assertThat(kindle.fetch(targetId, token, Telemetry.NONE, null)).isPresent();

            Instant limit = TestClock.clock().instant().minus(Duration.ofDays(7));
            assertThat(targets.batteryHistory(targetId))
                    .as("battery samples older than 7 days")
                    .extracting(BatterySampleEntity::getSampledMs)
                    .allSatisfy(sampled -> assertThat(sampled).isGreaterThanOrEqualTo(limit.toEpochMilli()));
        } finally {
            targets.deleteTarget(targetId);
        }
    }
}
