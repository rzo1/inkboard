package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.TargetStatus;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.TestClock;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.inject.Inject;
import jakarta.json.Json;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Adversary, M1 round 4 (MINOR, opt-in with {@code -Dinkboard.adversary.minor=true}).
 *
 * <p>With {@code sched=1}, {@code TargetService.expectedWakeUp} computes the next wake-up from
 * {@code lastSeen} with the schedule the target has <em>now</em>. The device, however, follows the
 * schedule it received with an earlier fetch: kindle-dash's loop calls {@code next-wakeup} at the
 * start of a cycle, before {@code refresh_dashboard}, and the wrapper reads the schedule stored by
 * the previous fetch. After the admin shortens the refresh hint (60 min -> 5 min), a device that is
 * exactly on time is shown LATE (and later OFFLINE after 30 min) for up to one old interval, i.e.
 * almost an hour, in the targets list and status page. The documented design says the status is
 * "exact" ("the next match ... as the device computes it").
 *
 * <p>Expected: the expected wake-up uses the schedule the device had at its last fetch (e.g. store
 * the schedule sent with the image, or the expected wake-up itself, on the target at fetch time).
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class ScheduleChangeStatusAdversaryComponentTest extends ComponentTestBase {

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private SecretCipher cipher;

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
    void shorteningTheRefreshHintDoesNotMakeAPunctualDeviceLate() {
        TestClock.set(Instant.parse("2026-12-07T09:00:05Z"));
        String token = kindle.newToken();
        TargetData hourly = TargetData.merge(TargetData.defaults("Flur"),
                Json.createObjectBuilder().add("refreshSeconds", 3600).build());
        String targetId = targets.createTarget(hourly, cipher.encrypt(token)).getId();
        try {
            // the device follows the hourly schedule ("0 * * * *") and reports sched=1
            assertThat(kindle.fetch(targetId, token, Telemetry.from(Map.of("sched", "1")), null)).isPresent();

            // one minute later the admin shortens the refresh hint to 5 minutes
            TestClock.advance(Duration.ofMinutes(1));
            targets.updateTarget(targetId, TargetData.merge(TargetData.of(targets.target(targetId)),
                    Json.createObjectBuilder().add("refreshSeconds", 300).build()));

            // 10:00 is the device's next wake-up; at 09:20 it is perfectly on time
            TestClock.set(Instant.parse("2026-12-07T09:20:00Z"));
            assertThat(targets.status(targets.target(targetId)).state())
                    .as("status 20 min after a punctual fetch on the hourly schedule the device follows")
                    .isEqualTo(TargetStatus.State.ONLINE);
        } finally {
            targets.deleteTarget(targetId);
        }
    }
}
