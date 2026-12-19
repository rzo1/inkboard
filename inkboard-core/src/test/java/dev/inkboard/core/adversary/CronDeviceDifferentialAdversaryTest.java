package dev.inkboard.core.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.core.kindle.CronSchedule;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Adversary, M1 round 3 (MINOR, opt-in with {@code -Dinkboard.adversary.minor=true}).
 *
 * <p>Differential test of {@code CronSchedule.next} against the device: the cron-parser 0.7.7 port
 * {@code kindle/test/next_wakeup_stub.py} plus the wrapper's DST fix in {@code kindle/next-wakeup}
 * (evaluate in the fixed current offset, accept only if the zone still has that offset at the
 * result). 3,200 random schedules in the device dialect, random instants 2026-2030 (40 % within
 * 3 h of a DST transition), 8 zones: 168 differ. Two causes, both contradict the class's claim
 * "Evaluation = the device":
 * <ol>
 *   <li><b>Day-of-week mismatch keeps hour and minute</b> (stub: "a day-of-week mismatch adds one
 *       day while keeping hour and minute"). The server restarts the day at 00:00. Up to ~24 h
 *       apart; latent in M1 (the refresh hint schedule has {@code *} as weekday), live as soon as
 *       transit windows with weekday filters produce schedules (M5).</li>
 *   <li><b>The second pass of a repeated hour is not visited by the device</b> when it is inside
 *       the first pass. The stub walks naive local time forward (never back to 02:00), and the
 *       wrapper's fixed-offset result lies in the new offset, so its check
 *       {@code offset_at(NOW+fix) = OFF_NOW} rejects it. The server counts both passes. Live in M1:
 *       hourly refresh hint ({@code 0 * * * *}), device reports {@code sched=1}, fetch at
 *       02:00 CEST on 2026-10-25: the server expects the next fetch at 02:00 CET (01:00Z) + 150 s,
 *       the device comes at 03:00 CET (02:00Z), so the target shows LATE for about 26 min once a
 *       year.</li>
 * </ol>
 * Expected: {@code next} returns what the device computes (vectors below verified with the stub).
 */
class CronDeviceDifferentialAdversaryTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void aWeekdayMismatchKeepsHourAndMinuteLikeTheDevice() {
        // baseline that does not interfere: midnight every day of January
        CronSchedule schedule = CronSchedule.of(List.of("0,30 8 * * 1", "0 0 * 1 *"));
        Instant sunday = OffsetDateTime.parse("2026-12-06T08:15+01:00").toInstant();
        // stub: Sun 08:30 matches minute/hour, weekday wrong -> +1 day keeping 08:30 -> Mon 08:30
        assertThat(schedule.next(sunday, BERLIN)).isEqualTo(Instant.parse("2026-12-07T07:30:00Z"));
    }

    @Test
    void theDeviceSkipsTheSecondPassOfTheRepeatedHourWhenItIsInTheFirst() {
        CronSchedule hourly = CronSchedule.of(List.of("0 * * * *"));
        Instant firstPass = OffsetDateTime.parse("2026-10-25T02:00+02:00").toInstant();
        // stub: naive 03:00 -> 03:00+01:00 = 02:00Z; wrapper fix in Etc/GMT-2: 03:00+02:00 = 01:00Z,
        // but Europe/Berlin has +01:00 there, not +02:00 -> rejected
        assertThat(hourly.next(firstPass, BERLIN)).isEqualTo(Instant.parse("2026-10-25T02:00:00Z"));
    }
}
