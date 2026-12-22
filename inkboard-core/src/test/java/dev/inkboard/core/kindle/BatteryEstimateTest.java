package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import dev.inkboard.core.target.QuietHours;
import dev.inkboard.core.target.TargetData;
import dev.inkboard.spi.schedule.RefreshWindow;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The battery table in guide/kindle.md ("Refresh and battery life"): wake-ups per day of each configuration, counted on the real device
 * schedule ({@link WindowSchedule} + {@link CronSchedule#next}, a week from Monday 2026-12-07), and the estimate of
 * {@link BatteryEstimate}. If a number here changes, the table in guide/kindle.md has to change with it.
 */
class BatteryEstimateTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Instant MONDAY = LocalDateTime.parse("2026-12-07T00:00").atZone(BERLIN).toInstant();
    private static final QuietHours NIGHT = TargetData.DEFAULT_QUIET_HOURS;
    /** An example commute: Mon-Fri 06:30-08:00 plus 10 min lead time (transit module default). */
    private static final int START = 6 * 60 + 20;
    private static final int END = 8 * 60;

    private static double wakes(int refreshSeconds, QuietHours quiet, int windowStep) {
        List<String> baseline = WindowSchedule.baseline(refreshSeconds, quiet);
        List<RefreshWindow> windows = windowStep == 0 ? List.of()
                : List.of(new RefreshWindow(EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), START, END, windowStep));
        CronSchedule schedule = CronSchedule.of(WindowSchedule.expressions(baseline,
                RefreshHintSchedule.periodMinutes(refreshSeconds), quiet, windows));
        return RefreshHintSchedule.wakesPerDay(schedule, BERLIN, MONDAY);
    }

    @Test
    void theReadmeTable() {
        // A: M8 defaults (every 5 min around the clock, kindle-dash's 10 s pause)
        assertThat(wakes(300, null, 0)).isEqualTo(288.0);
        assertThat(BatteryEstimate.days(288, BatteryEstimate.AWAKE_SECONDS_UPSTREAM)).isCloseTo(4.9, within(0.05));
        // B: the same schedule with the M9 scripts (3 s abort window)
        assertThat(BatteryEstimate.days(288)).isCloseTo(7.7, within(0.05));
        // C: every 30 min around the clock
        assertThat(wakes(1800, null, 0)).isEqualTo(48.0);
        assertThat(BatteryEstimate.days(48)).isCloseTo(26.7, within(0.05));
        // D: M9 default: every 30 min, quiet 23:00-05:00
        assertThat(wakes(1800, NIGHT, 0)).isEqualTo(36.0);
        assertThat(BatteryEstimate.days(36)).isCloseTo(30.5, within(0.05));
        // E: D plus the commute window every 3 min (transit default)
        double commute3 = wakes(1800, NIGHT, 3);
        assertThat(commute3).isCloseTo((5 * 67 + 2 * 36) / 7.0, within(1e-9));
        assertThat(BatteryEstimate.days(commute3)).isCloseTo(24.2, within(0.05));
        // F: every 5 min in the window
        double commute5 = wakes(1800, NIGHT, 5);
        assertThat(commute5).isCloseTo((5 * 53 + 2 * 36) / 7.0, within(1e-9));
        assertThat(BatteryEstimate.days(commute5)).isCloseTo(26.7, within(0.05));
        // G: every 2 min in the window
        double commute2 = wakes(1800, NIGHT, 2);
        assertThat(commute2).isCloseTo((5 * 83 + 2 * 36) / 7.0, within(1e-9));
        assertThat(BatteryEstimate.days(commute2)).isCloseTo(21.8, within(0.05));
        // H: every 60 min, quiet 23:00-05:00
        assertThat(wakes(3600, NIGHT, 0)).isEqualTo(18.0);
        assertThat(BatteryEstimate.days(18)).isCloseTo(38.8, within(0.05));
        // I: M5/M8 transit with the old 5 min default and no quiet hours (old scripts)
        double old = wakes(300, null, 3);
        assertThat(old).isCloseTo((5 * 315 + 2 * 288) / 7.0, within(1e-9));
        assertThat(BatteryEstimate.days(old, BatteryEstimate.AWAKE_SECONDS_UPSTREAM)).isCloseTo(4.6, within(0.05));
    }

    @Test
    void theModel() {
        // no wake-ups at all: suspend only, 24 mAh a day
        assertThat(BatteryEstimate.mahPerDay(0, 12)).isEqualTo(24.0);
        assertThat(BatteryEstimate.days(0)).isCloseTo(1420 * 0.9 / 24, within(1e-9));
        // one wake-up of 12 s at 150 mA = 0.5 mAh (minus the 12 s it is not suspended)
        assertThat(BatteryEstimate.mahPerDay(1, 12) - BatteryEstimate.mahPerDay(0, 12))
                .isCloseTo(0.5 - 12 / 3600.0, within(1e-9));
    }
}
