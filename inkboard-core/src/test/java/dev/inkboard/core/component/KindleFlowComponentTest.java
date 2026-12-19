package dev.inkboard.core.component;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.KindleService;
import dev.inkboard.core.render.RenderService;
import dev.inkboard.core.target.BatterySampleEntity;
import dev.inkboard.core.target.PageEntity;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.core.target.TargetEntity;
import dev.inkboard.core.target.TargetService;
import dev.inkboard.core.target.TargetStatus.State;
import dev.inkboard.core.target.Telemetry;
import dev.inkboard.core.target.WidgetData;
import dev.inkboard.core.testsupport.ComponentTestBase;
import dev.inkboard.core.testsupport.TestClock;
import dev.inkboard.spi.security.SecretCipher;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.apache.openejb.junit5.ExtensionMode;
import org.apache.openejb.junit5.RunWithApplicationComposer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Kindle fetches through the real services, transactions and database with a controllable clock:
 * token check, status over time, telemetry, battery history, playlist, preview = Kindle image.
 */
@RunWithApplicationComposer(mode = ExtensionMode.PER_ALL)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class KindleFlowComponentTest extends ComponentTestBase {

    private static final Telemetry NOTHING = Telemetry.NONE;

    @Inject
    private TargetService targets;

    @Inject
    private KindleService kindle;

    @Inject
    private RenderService render;

    @Inject
    private SecretCipher cipher;

    private String targetId;
    private String token;

    @BeforeEach
    void createTarget() {
        TestClock.reset();
        token = kindle.newToken();
        // the M1 setting this class was written for: every 5 minutes around the clock (M9 defaults: 30 min, quiet 23-05)
        TargetData fiveMinutes = TargetData.merge(TargetData.defaults("Küche"), jakarta.json.Json.createObjectBuilder()
                .add("refreshSeconds", 300).addNull("quietHours").build());
        targetId = targets.createTarget(fiveMinutes, cipher.encrypt(token)).getId();
    }

    @AfterEach
    void deleteTarget() {
        targets.deleteTarget(targetId);
        TestClock.reset();
    }

    @Test
    void theStatusGoesFromNeverSeenToOnlineLateAndOffline() {
        assertThat(state()).isEqualTo(State.NEVER_SEEN);

        assertThat(fetch(token, Telemetry.parse("55", "0", null, null, null, null, "1"))).isPresent();
        assertThat(state()).isEqualTo(State.ONLINE);

        TestClock.advance(Duration.ofMinutes(7));
        assertThat(state()).isEqualTo(State.ONLINE);
        TestClock.advance(Duration.ofMinutes(1));
        assertThat(state()).isEqualTo(State.LATE);
        TestClock.advance(Duration.ofMinutes(23));
        assertThat(state()).isEqualTo(State.OFFLINE);

        fetch(token, NOTHING);
        assertThat(state()).isEqualTo(State.ONLINE);
        assertThat(target().getLastSeenMs()).isEqualTo(TestClock.clock().millis());
    }

    @Test
    void aWrongTokenOrUnknownTargetChangesNothing() {
        assertThat(kindle.fetch(targetId, "wrong", Telemetry.parse("1", null, null, null, null, null, null), null))
                .isEmpty();
        assertThat(kindle.fetch(targetId, null, NOTHING, null)).isEmpty();
        assertThat(kindle.fetch("00000000-0000-4000-8000-000000000000", token, NOTHING, null)).isEmpty();
        assertThat(kindle.fetch("not-an-id", token, NOTHING, null)).isEmpty();

        assertThat(target().getLastSeenMs()).isNull();
        assertThat(target().getLastBattery()).isNull();
    }

    @Test
    void aTokenEncryptedWithAnotherKeyIsNoValidTokenInsteadOfAnError() {
        // a database restored without its secret.key: the stored token was encrypted with a different key
        byte[] otherKey = new byte[32];
        java.util.Arrays.fill(otherKey, (byte) 7);
        String foreign = new dev.inkboard.core.security.AesGcmSecretCipher(otherKey).encrypt(token);
        String restored = targets.createTarget(TargetData.defaults("Flur"), foreign).getId();
        try {
            assertThat(kindle.fetch(restored, token, NOTHING, null)).as("refused like a wrong token").isEmpty();
            assertThat(kindle.fetch(restored, null, NOTHING, null)).isEmpty();
            assertThat(kindle.token(targets.target(restored))).isEmpty();
            assertThat(targets.target(restored).getLastSeenMs()).isNull();
            assertThat(kindle.token(target())).contains(token);
        } finally {
            targets.deleteTarget(restored);
        }
    }

    @Test
    void telemetryIsStoredAndGarbageKeepsTheLastGoodValues() {
        fetch(token, Telemetry.from(java.util.Map.of("battery", "80", "charging", "1", "wifi", "55", "fw", "5.16.2",
                "model", "PW3", "uptime", "120", "script", "1", "temp", "21", "sched", "1", "last", "size")));
        TestClock.advance(Duration.ofMinutes(5));
        fetch(token, Telemetry.parse("1000", "perhaps", "<b>", "x".repeat(99), "a\nb", "-1", ";"));

        TargetEntity target = target();
        assertThat(target.getLastBattery()).isEqualTo(80);
        assertThat(target.getLastCharging()).isTrue();
        assertThat(target.getLastWifi()).isEqualTo(55);
        assertThat(target.getLastFirmware()).isEqualTo("5.16.2");
        assertThat(target.getLastModel()).isEqualTo("PW3");
        assertThat(target.getLastUptimeSeconds()).isEqualTo(120L);
        assertThat(target.getLastScript()).isEqualTo(1);
        assertThat(target.getLastTemperature()).isEqualTo(21);
        assertThat(target.getLastScheduled()).isTrue();
        assertThat(target.getLastResult()).isEqualTo("size");
        assertThat(targets.status(target).flags()).contains("RESOLUTION_MISMATCH");
        assertThat(target.getLastSeenMs()).isEqualTo(TestClock.clock().millis());
    }

    @Test
    void theBatteryHistoryIsSampledAtMostEveryThirtyMinutesAndKeptForSevenDays() {
        for (int i = 0; i < 6; i++) {
            fetch(token, Telemetry.parse(Integer.toString(90 - i), null, null, null, null, null, null));
            TestClock.advance(Duration.ofMinutes(10));
        }
        // fetches at 0, 10, ..., 50 minutes: samples at 0 and 30
        assertThat(targets.batteryHistory(targetId)).extracting(BatterySampleEntity::getLevel)
                .containsExactly(90, 87);
        TestClock.advance(Duration.ofMinutes(10));
        fetch(token, Telemetry.parse("80", null, null, null, null, null, null));
        assertThat(targets.batteryHistory(targetId)).extracting(BatterySampleEntity::getLevel)
                .containsExactly(90, 87, 80);

        // almost a week later (minute 10120): samples older than 7 days (minutes 0 and 30) are purged
        TestClock.advance(Duration.ofDays(7).minusMinutes(30));
        fetch(token, Telemetry.parse("40", null, null, null, null, null, null));
        assertThat(targets.batteryHistory(targetId)).extracting(BatterySampleEntity::getLevel)
                .containsExactly(80, 40);
        // fetches without a battery value add nothing, but still drop what is now older than 7 days
        // (the sample of minute 60)
        TestClock.advance(Duration.ofHours(1));
        fetch(token, NOTHING);
        assertThat(targets.batteryHistory(targetId)).extracting(BatterySampleEntity::getLevel).containsExactly(40);
        assertThat(target().getLastBattery()).isEqualTo(40);
    }

    @Test
    void thePlaylistRotatesThroughTheEnabledPages() {
        PageEntity first = targets.createPage(targetId, "Eins", List.of(clock()));
        PageEntity second = targets.createPage(targetId, "Zwei", List.of(clock()));
        PageEntity third = targets.createPage(targetId, "Drei", List.of(clock()));
        targets.updatePage(targetId, third.getId(), null, false, null);

        assertThat(fetch(token, NOTHING)).isPresent();
        assertThat(target().getCursorPageId()).isEqualTo(first.getId());
        fetch(token, NOTHING);
        assertThat(target().getCursorPageId()).isEqualTo(second.getId());
        fetch(token, NOTHING);
        assertThat(target().getCursorPageId()).isEqualTo(first.getId());
        kindle.fetch(targetId, token, NOTHING, "prev");
        assertThat(target().getCursorPageId()).isEqualTo(second.getId());
    }

    @Test
    void thePreviewIsByteIdenticalToTheKindleImageForTheSameClock() {
        targets.createPage(targetId, "Start", List.of(clock()));
        byte[] kindleImage = fetch(token, Telemetry.parse("42", "0", null, null, null, null, null)).orElseThrow().png();

        TargetEntity target = target();
        List<WidgetData> widgets = targets.widgets(targets.pages(targetId).getFirst().getId());
        byte[] preview = render.pagePng(widgets, render.context(target), TargetData.of(target).footer());
        // what GET .../preview.png?view=device&at=<the same instant> renders
        byte[] atPreview = render.pagePng(widgets,
                render.context(target, java.time.Clock.fixed(TestClock.clock().instant(), java.time.ZoneOffset.UTC)),
                TargetData.of(target).footer(), true);

        assertThat(preview).isEqualTo(kindleImage);
        assertThat(atPreview).isEqualTo(kindleImage);
    }

    @Test
    void pagesOutsideTheirTimeWindowsAreSkippedAndNothingEligibleShowsTheBuiltInPage() {
        // TestClock.START is Sunday 14:05 in Europe/Berlin
        PageEntity morning = targets.createPage(targetId, "Morgen", List.of(clock()));
        targets.replaceWindows(targetId, morning.getId(), List.of(new dev.inkboard.core.kindle.PageWindow(6 * 60,
                9 * 60, java.util.EnumSet.allOf(java.time.DayOfWeek.class))));
        PageEntity disabled = targets.createPage(targetId, "Aus", List.of(clock()));
        targets.updatePage(targetId, disabled.getId(), null, false, null);

        byte[] builtIn = fetch(token, NOTHING).orElseThrow().png();
        TargetEntity target = target();
        assertThat(builtIn).isEqualTo(render.noPagesPng(render.context(target), TargetData.of(target).footer()));

        TestClock.set(java.time.Instant.parse("2026-12-07T06:30:00Z"));
        fetch(token, NOTHING);
        assertThat(target().getCursorPageId()).isEqualTo(morning.getId());

        // every page disabled is a valid playlist: the built-in page again
        targets.updatePage(targetId, morning.getId(), null, false, null);
        byte[] again = fetch(token, NOTHING).orElseThrow().png();
        assertThat(again).isEqualTo(render.noPagesPng(render.context(target()), TargetData.of(target()).footer()));
    }

    private Optional<KindleService.Image> fetch(String accessToken, Telemetry telemetry) {
        return kindle.fetch(targetId, accessToken, telemetry, null);
    }

    private State state() {
        return targets.status(target()).state();
    }

    private TargetEntity target() {
        return targets.target(targetId);
    }

    private static WidgetData clock() {
        return new WidgetData(null, "core.clock", 0, 0, 12, 4, "{}");
    }
}
