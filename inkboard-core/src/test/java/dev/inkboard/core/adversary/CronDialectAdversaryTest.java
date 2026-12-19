package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.core.kindle.CronSchedule;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M1 round 2 (MINOR, opt-in with {@code -Dinkboard.adversary.minor=true}).
 *
 * <p>{@code CronSchedule} claims to validate and evaluate "the dialect of the device's cron-parser
 * 0.7.7". Compared with the device side (wrapper validator {@code cron_expr} in
 * {@code kindle/next-wakeup}, and the cron-parser port {@code kindle/test/next_wakeup_stub.py}):
 * <ul>
 *   <li>the server accepts expressions the device rejects. The device validates the whole
 *       {@code X-Inkboard-Schedule} and, if one expression is invalid, ignores the header and keeps
 *       its previous schedule, while the server computes the status from the new one;</li>
 *   <li>day-of-month and day-of-week: the server ORs them ("like classic cron"), cron-parser 0.7.7
 *       ANDs them (stub: "day of month and day of week must both match").</li>
 * </ul>
 * Latent in M1 ({@code RefreshHintSchedule} emits none of these), live once M5 generates
 * schedules.
 */
class CronDialectAdversaryTest {

    private static final String BASELINE = "*/30 * * * *";

    @Test
    void expressionsTheDeviceRejectsAreRejected() {
        // dow 7 (device: 0..6), month names (device: weekday names only), steps above the field maximum
        for (String expression : new String[] {"0 8 * * 7", "0 8 * JAN *", "*/60 * * * *", "0 */24 * * *"}) {
            assertThatThrownBy(() -> CronSchedule.of(List.of(expression, BASELINE)))
                    .as("'%s' is rejected by the Kindle's validator (cron_expr)", expression)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void dayOfMonthAndDayOfWeekAreAndedLikeOnTheDevice() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        // Friday 2026-12-11 00:30: "08:00 on Friday the 13th" does not match today on the device
        CronSchedule schedule = CronSchedule.of(List.of("0 8 13 * 5", "0 0 * * *"));
        Instant after = ZonedDateTime.of(2026, 12, 11, 0, 30, 0, 0, berlin).toInstant();
        assertThat(schedule.next(after, berlin))
                .as("next wake-up as cron-parser 0.7.7 computes it (baseline midnight)")
                .isEqualTo(ZonedDateTime.of(2026, 12, 12, 0, 0, 0, 0, berlin).toInstant());
    }
}
