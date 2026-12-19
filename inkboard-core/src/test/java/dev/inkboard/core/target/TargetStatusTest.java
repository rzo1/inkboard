package dev.inkboard.core.target;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.target.TargetStatus.State;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TargetStatusTest {

    private static final Instant NOW = Instant.parse("2026-12-06T13:00:00Z");

    @Test
    void neverSeenOnlineLateOfflineForTheDefaultFiveMinuteRefresh() {
        assertThat(state(null, 300)).isEqualTo(State.NEVER_SEEN);
        assertThat(state(Duration.ZERO, 300)).isEqualTo(State.ONLINE);
        // refresh + max(2 min, refresh / 2) = 7.5 min
        assertThat(state(Duration.ofSeconds(450), 300)).isEqualTo(State.ONLINE);
        assertThat(state(Duration.ofSeconds(451), 300)).isEqualTo(State.LATE);
        // max(4 x refresh, 30 min) = 30 min
        assertThat(state(Duration.ofMinutes(30), 300)).isEqualTo(State.LATE);
        assertThat(state(Duration.ofMinutes(30).plusSeconds(1), 300)).isEqualTo(State.OFFLINE);
        assertThat(state(Duration.ofSeconds(-30), 300)).as("clock skew").isEqualTo(State.ONLINE);
    }

    @Test
    void limitsScaleWithLongRefreshIntervals() {
        // one hour: online up to 1.5 h, offline after 4 h
        assertThat(state(Duration.ofMinutes(90), 3600)).isEqualTo(State.ONLINE);
        assertThat(state(Duration.ofMinutes(91), 3600)).isEqualTo(State.LATE);
        assertThat(state(Duration.ofHours(4), 3600)).isEqualTo(State.LATE);
        assertThat(state(Duration.ofHours(4).plusSeconds(1), 3600)).isEqualTo(State.OFFLINE);
        // 30 s: the 2 minute grace applies
        assertThat(state(Duration.ofSeconds(150), 30)).isEqualTo(State.ONLINE);
        assertThat(state(Duration.ofSeconds(151), 30)).isEqualTo(State.LATE);
    }

    @Test
    void batteryLowUnlessCharging() {
        assertThat(TargetStatus.of(NOW, 300, 20, false, null, NOW).flags()).containsExactly("BATTERY_LOW");
        assertThat(TargetStatus.of(NOW, 300, 20, null, null, NOW).batteryLow()).isTrue();
        assertThat(TargetStatus.of(NOW, 300, 20, true, null, NOW).batteryLow()).isFalse();
        assertThat(TargetStatus.of(NOW, 300, 21, false, null, NOW).batteryLow()).isFalse();
        assertThat(TargetStatus.of(NOW, 300, null, null, null, NOW).flags()).isEmpty();
    }

    @Test
    void scriptOutdatedComparesWithTheServersScriptVersion() {
        // M9: version 2 (battery-first env.sh and dash.sh)
        assertThat(TelemetryPolicy.INKBOARD_SCRIPT_VERSION).isEqualTo(2);
        assertThat(TargetStatus.of(NOW, 300, null, null, 0, NOW).scriptOutdated()).isTrue();
        assertThat(TargetStatus.of(NOW, 300, null, null, 1, NOW).scriptOutdated()).isTrue();
        assertThat(TargetStatus.of(NOW, 300, null, null, 2, NOW).scriptOutdated()).isFalse();
        assertThat(TargetStatus.of(NOW, 300, null, null, 3, NOW).scriptOutdated()).isFalse();
        assertThat(TargetStatus.of(NOW, 300, null, null, null, NOW).scriptOutdated()).isFalse();
        assertThat(TargetStatus.of(NOW, 300, 5, false, 0, NOW).flags())
                .containsExactly("BATTERY_LOW", "SCRIPT_OUTDATED");
    }

    @Test
    void anExpectedIntervalFromTheScheduleReplacesTheRefreshHint() {
        // the device follows a schedule that next fires in 3 hours: 2 hours after its fetch it is online
        Instant seen = NOW.minus(Duration.ofHours(2));
        assertThat(TargetStatus.of(seen, Duration.ofHours(3), null, null, null, NOW).state()).isEqualTo(State.ONLINE);
        assertThat(TargetStatus.of(seen, 300, null, null, null, NOW).state()).isEqualTo(State.OFFLINE);
    }

    private static State state(Duration age, int refreshSeconds) {
        return TargetStatus.state(age == null ? null : NOW.minus(age), refreshSeconds, NOW);
    }

    @Test
    void aScheduledDeviceIsOnlineUntil120SecondsAfterItsExpectedWakeUp() {
        java.time.Instant seen = java.time.Instant.parse("2026-12-06T10:00:00Z");
        java.time.Instant expected = java.time.Instant.parse("2026-12-06T10:30:00Z");
        assertThat(TelemetryPolicy.SCHEDULED_WAKE_LATENCY).isEqualTo(Duration.ofSeconds(120));
        assertThat(TargetStatus.ofScheduled(seen, expected, 50, false, 1, java.time.Instant.parse("2026-12-06T10:32:00Z"))
                .state()).isEqualTo(State.ONLINE);
        assertThat(TargetStatus.ofScheduled(seen, expected, 50, false, 1, java.time.Instant.parse("2026-12-06T10:32:01Z"))
                .state()).isEqualTo(State.LATE);
        assertThat(TargetStatus.ofScheduled(seen, expected, 50, false, 1, java.time.Instant.parse("2026-12-06T12:00:00Z"))
                .state()).isEqualTo(State.LATE);
        assertThat(TargetStatus.ofScheduled(seen, expected, 50, false, 1, java.time.Instant.parse("2026-12-06T12:00:01Z"))
                .state()).isEqualTo(State.OFFLINE);
        assertThat(TargetStatus.ofScheduled(seen, expected, 10, false, 0, java.time.Instant.parse("2026-12-06T10:01:00Z"))
                .flags()).containsExactly("BATTERY_LOW", "SCRIPT_OUTDATED");
    }

    @Test
    void aWakeUpAfterTheQuietHoursDoesNotStretchOfflineToFourNights() {
        // last fetch 22:30, quiet hours until 05:00 (expected), regular interval 30 min
        Instant seen = Instant.parse("2026-12-06T22:30:00Z");
        Instant expected = Instant.parse("2026-12-07T05:00:00Z");
        Duration regular = Duration.ofMinutes(30);
        assertThat(scheduled(seen, expected, regular, "2026-12-07T03:00:00Z")).isEqualTo(State.ONLINE);
        assertThat(scheduled(seen, expected, regular, "2026-12-07T05:02:00Z")).isEqualTo(State.ONLINE);
        assertThat(scheduled(seen, expected, regular, "2026-12-07T05:02:01Z")).isEqualTo(State.LATE);
        // as many missed wake-ups as without the night: max(4 x 30 min, 30 min) - 30 min = 90 min after 05:00
        assertThat(scheduled(seen, expected, regular, "2026-12-07T06:30:00Z")).isEqualTo(State.LATE);
        assertThat(scheduled(seen, expected, regular, "2026-12-07T06:30:01Z")).isEqualTo(State.OFFLINE);
        // the old form (regular = gap) keeps its meaning: offline after 4 gaps
        assertThat(TargetStatus.ofScheduled(seen, expected, null, null, null, Instant.parse("2026-12-07T06:31:00Z"))
                .state()).isEqualTo(State.LATE);
    }

    @Test
    void aDeviceWithoutTheScheduleExpectedInTheQuietHoursIsExpectedAtTheirEnd() {
        TargetEntity target = new TargetEntity("t", 0);
        target.setTimezone("UTC");
        target.setRefreshSeconds(1800);
        target.setQuietHours(new QuietHours(23 * 60, 5 * 60));
        Instant seen = Instant.parse("2026-12-06T22:50:00Z");
        // 23:20 is quiet: moved to 05:00, 5 h 40 min later
        Duration shift = TargetService.quietShift(target, seen);
        assertThat(shift).isEqualTo(Duration.ofHours(5).plusMinutes(40));
        assertThat(TargetStatus.of(seen, Duration.ofMinutes(30), shift, null, null, null,
                Instant.parse("2026-12-07T05:15:00Z")).state()).isEqualTo(State.ONLINE);
        assertThat(TargetStatus.of(seen, Duration.ofMinutes(30), shift, null, null, null,
                Instant.parse("2026-12-07T05:16:00Z")).state()).isEqualTo(State.LATE);
        assertThat(TargetStatus.of(seen, Duration.ofMinutes(30), shift, null, null, null,
                Instant.parse("2026-12-07T06:31:00Z")).state()).isEqualTo(State.OFFLINE);
        // outside the quiet hours, and without them: no shift
        assertThat(TargetService.quietShift(target, Instant.parse("2026-12-06T12:00:00Z"))).isZero();
        target.setQuietHours(null);
        assertThat(TargetService.quietShift(target, seen)).isZero();
    }

    /**
     * M9 final review: a device with {@code sched=0} wakes by its single fallback expression only. Quiet hours that
     * end off the period (23:00-06:02, every 5 min) put the end-of-quiet wake-up into its own hour group, which the
     * fallback leaves out: after 22:55 the device comes at 07:00, not at 06:02. The guess "hint after last seen,
     * moved to the end of the quiet hours" showed it OFFLINE from 06:32 on.
     */
    @Test
    void aDeviceWithoutTheWrapperIsExpectedAtTheNextMatchOfItsFallbackExpression() throws Exception {
        TargetEntity target = new TargetEntity("t", 0);
        target.setTimezone("UTC");
        target.setRefreshSeconds(300);
        target.setQuietHours(new QuietHours(23 * 60, 6 * 60 + 2));
        target.setLastScheduled(false);
        Instant seen = Instant.parse("2026-12-06T22:55:00Z");
        target.setLastSeenMs(seen.toEpochMilli());
        assertThat(dev.inkboard.core.kindle.RefreshHintSchedule.fallbackExpression(target)).isEqualTo("*/5 7-22 * * *");
        assertThat(TargetService.fallbackWakeUp(target, seen)).isEqualTo(Instant.parse("2026-12-07T07:00:00Z"));

        TargetService service = new TargetService();
        java.lang.reflect.Field clock = TargetService.class.getDeclaredField("clock");
        clock.setAccessible(true);
        clock.set(service, java.time.Clock.fixed(Instant.parse("2026-12-07T06:45:00Z"), java.time.ZoneOffset.UTC));
        assertThat(service.expectedContact(target)).isEqualTo(Instant.parse("2026-12-07T07:00:00Z"));
        assertThat(service.status(target).state()).isEqualTo(State.ONLINE);
        clock.set(service, java.time.Clock.fixed(Instant.parse("2026-12-07T07:02:01Z"), java.time.ZoneOffset.UTC));
        assertThat(service.status(target).state()).isEqualTo(State.LATE);
        clock.set(service, java.time.Clock.fixed(Instant.parse("2026-12-07T07:30:01Z"), java.time.ZoneOffset.UTC));
        assertThat(service.status(target).state()).isEqualTo(State.OFFLINE);

        // without a sched report the hint (moved out of the quiet hours) still applies
        target.setLastScheduled(null);
        assertThat(service.expectedContact(target)).isEqualTo(Instant.parse("2026-12-07T06:02:00Z"));
    }

    private static State scheduled(Instant seen, Instant expected, Duration regular, String now) {
        return TargetStatus.ofScheduled(seen, expected, regular, null, null, null, Instant.parse(now)).state();
    }
}
