package dev.inkboard.core.kindle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

class CronScheduleTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void theRefreshHintBecomesOneBaselineExpressionWithEqualPeriods() {
        assertThat(RefreshHintSchedule.expression(300)).isEqualTo("*/5 * * * *");
        assertThat(RefreshHintSchedule.expression(1800)).isEqualTo("*/30 * * * *");
        assertThat(RefreshHintSchedule.expression(30)).isEqualTo("* * * * *");
        assertThat(RefreshHintSchedule.expression(420)).as("7 min -> 6").isEqualTo("*/6 * * * *");
        assertThat(RefreshHintSchedule.expression(3600)).isEqualTo("0 * * * *");
        assertThat(RefreshHintSchedule.expression(5 * 3600)).as("5 h -> 4 or 6").isIn("0 */4 * * *", "0 */6 * * *");
        assertThat(RefreshHintSchedule.expression(86_400)).isEqualTo("0 0 * * *");
        for (int seconds = 30; seconds <= 86_400; seconds += 30) {
            CronSchedule.of(List.of(RefreshHintSchedule.expression(seconds)));
        }
    }

    @Test
    void nextMatchInTheTargetZone() {
        CronSchedule every30 = CronSchedule.of(List.of("*/30 * * * *"));
        assertThat(every30.header()).isEqualTo("*/30 * * * *");
        assertThat(every30.next(Instant.parse("2026-12-06T13:05:10Z"), BERLIN))
                .isEqualTo(Instant.parse("2026-12-06T13:30:00Z"));
        assertThat(every30.next(Instant.parse("2026-12-06T13:30:00Z"), BERLIN))
                .as("strictly after").isEqualTo(Instant.parse("2026-12-06T14:00:00Z"));

        // morning list on weekdays plus a baseline every 3 hours: 06:00 Berlin on Monday = 05:00Z
        CronSchedule transit = CronSchedule.of(List.of("0,10,20,30,40,50 6-7 * * MON-FRI", "0 */3 * * *"));
        assertThat(transit.next(Instant.parse("2026-12-07T04:50:00Z"), BERLIN))
                .isEqualTo(Instant.parse("2026-12-07T05:00:00Z"));
        assertThat(transit.next(Instant.parse("2026-12-07T05:00:00Z"), BERLIN))
                .isEqualTo(Instant.parse("2026-12-07T05:10:00Z"));
        assertThat(transit.next(Instant.parse("2026-12-06T05:00:00Z"), BERLIN)).as("Sunday: baseline only")
                .isEqualTo(Instant.parse("2026-12-06T08:00:00Z"));
    }

    /** Test vectors of the device's validator ({@code kindle/test/run.sh}, "schedule validation"). */
    @Test
    void theDevicesValidatorTestVectors() {
        String sched = "30,33,36,39,42,45,48,51,54,57 6 * * 1-5;*/3 7 * * 1-5;0 8 * * 1-5;0,30 * * * *";
        for (String valid : List.of("*/5 * * * *", "0,30 * * * *", "2,32 8-17 * * MON-FRI", "0 6 * * sun-sat",
                "0 0 1 1 0", "59 23 31 12 6", sched)) {
            assertThat(CronSchedule.deviceAccepts(valid)).as(valid).isTrue();
        }
        String seventeen = String.join(";", java.util.Collections.nCopies(17, "0 * * * *"));
        for (String invalid : List.of("", "* * * *", "* * * * * *", "30-59/3 6 * * 1-5", "*/0 * * * *",
                "*/60 * * * *", "60 * * * *", "0 24 * * *", "0 0 0 * *", "0 0 * 13 *", "0 0 * * 7", "5-1 * * * *",
                "1,,2 * * * *", ",1 * * * *", "a * * * *", "0 6 * * MON-FUN", "* * * * * ; rm -rf /", "$(id) * * * *",
                "0 6 * * 1-2-3", "0 6 * * 1\n* * * * *".replace("\\n", "\n"), seventeen, "0 6 * * 1;;0 7 * * 1",
                "0 8 * JAN *", "0 */24 * * *")) {
            assertThat(CronSchedule.deviceAccepts(invalid)).as(invalid).isFalse();
        }
    }

    @Test
    void dstLikeTheDevice() {
        // spring forward 2027-03-28: 01:50 CET -> 03:00 CEST is the next half hour (10 min)
        CronSchedule halfHours = CronSchedule.of(List.of("0,30 * * * *"));
        assertThat(halfHours.next(Instant.parse("2027-03-28T00:50:00Z"), BERLIN))
                .isEqualTo(Instant.parse("2027-03-28T01:00:00Z"));
        // fall back 2026-10-25: 02:10 CEST, "02:30" is 20 min later in the first pass (not 80)
        assertThat(halfHours.next(Instant.parse("2026-10-25T00:10:00Z"), BERLIN))
                .isEqualTo(Instant.parse("2026-10-25T00:30:00Z"));
        // from inside the first pass the device never reaches the second one: 02:30 CEST -> 03:00 CET
        // (the wrapper's fixed-offset result 03:00+02:00 is refused, Berlin has +01:00 then)
        assertThat(halfHours.next(Instant.parse("2026-10-25T00:30:00Z"), BERLIN))
                .isEqualTo(Instant.parse("2026-10-25T02:00:00Z"));
        // from inside the second pass: 02:10 CET -> 02:30 CET
        assertThat(halfHours.next(Instant.parse("2026-10-25T01:10:00Z"), BERLIN))
                .isEqualTo(Instant.parse("2026-10-25T01:30:00Z"));
        // a time inside the gap does not exist that day
        assertThat(CronSchedule.of(List.of("30 2 * * *")).next(Instant.parse("2027-03-28T00:00:00Z"), BERLIN))
                .isEqualTo(Instant.parse("2027-03-29T00:30:00Z"));
    }

    @Test
    void aWeekdayMismatchAddsOneDayAndKeepsTheTimeLikeTheDevice() {
        // Sunday 08:15: 08:30 matches minute and hour, the weekday does not -> Monday 08:30, not 08:00
        CronSchedule mondays = CronSchedule.of(List.of("0,30 8 * * 1", "0 0 * 1 *"));
        assertThat(mondays.next(Instant.parse("2026-12-06T07:15:00Z"), BERLIN))
                .isEqualTo(Instant.parse("2026-12-07T07:30:00Z"));
    }

    /** {@code cron-device-vectors.txt}: generated once with the device's Python reference. */
    @Test
    void deviceVectors() throws Exception {
        List<String> lines;
        try (java.io.InputStream in = getClass().getResourceAsStream("/kindle/cron-device-vectors.txt")) {
            lines = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).lines()
                    .filter(line -> !line.isBlank() && !line.startsWith("#")).toList();
        }
        assertThat(lines).hasSizeGreaterThanOrEqualTo(300);
        for (String line : lines) {
            String[] parts = line.split("\\|");
            Instant now = Instant.ofEpochSecond(Long.parseLong(parts[2]));
            assertThat(CronSchedule.parse(parts[0]).next(now, ZoneId.of(parts[1])))
                    .as(line).isEqualTo(Instant.ofEpochSecond(Long.parseLong(parts[3])));
        }
    }

    @Test
    void dayOfMonthAndWeekdayMustBothMatch() {
        // Friday the 13th at 08:00: next is 2027-08-13
        CronSchedule friday13 = CronSchedule.of(List.of("0 8 13 * 5", "0 0 * * *"));
        assertThat(CronSchedule.of(List.of("0 8 13 * 5;0 0 1 1 *".split(";")[0], "*/30 * * * *")).header())
                .isEqualTo("0 8 13 * 5;*/30 * * * *");
        assertThat(friday13.next(Instant.parse("2026-12-11T07:00:00Z"), BERLIN))
                .isEqualTo(Instant.parse("2026-12-11T23:00:00Z"));
    }

    @Test
    void onlyTheDevicesDialectIsAccepted() {
        assertThatThrownBy(() -> CronSchedule.of(List.of("0-30/5 * * * *"))).as("A-B/N")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CronSchedule.of(List.of("0 6 * * MON"))).as("no baseline")
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CronSchedule.of(List.of("* * * *"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CronSchedule.of(List.of("61 * * * *"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CronSchedule.of(List.of("*/5 * * * *\n"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CronSchedule.of(java.util.Collections.nCopies(17, "* * * * *")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CronSchedule.of(List.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
