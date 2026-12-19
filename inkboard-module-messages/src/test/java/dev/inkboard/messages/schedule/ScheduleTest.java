package dev.inkboard.messages.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.json.Json;
import jakarta.json.JsonReader;
import jakarta.json.JsonValue;
import java.io.StringReader;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Schedule windows in Europe/Berlin, including both DST changes of 2026. */
class ScheduleTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private static boolean at(Schedule schedule, String instant) {
        return schedule.activeAt(Instant.parse(instant), BERLIN);
    }

    private static Schedule window(int start, int end, DayOfWeek... days) {
        return new Schedule(null, null, days.length == 0 ? Set.of() : EnumSet.of(days[0], days), start, end);
    }

    @Test
    void anEmptyScheduleIsAlwaysActive() {
        assertThat(Schedule.ALWAYS.isAlways()).isTrue();
        assertThat(at(Schedule.ALWAYS, "2026-12-06T13:05:00Z")).isTrue();
    }

    @Test
    void morningWindowOnWeekdaysInBerlinTime() {
        Schedule morning = window(6 * 60, 9 * 60, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY, DayOfWeek.FRIDAY);
        // Monday 7 December 2026, winter time (UTC+1)
        assertThat(at(morning, "2026-12-07T04:59:59Z")).isFalse();
        assertThat(at(morning, "2026-12-07T05:00:00Z")).isTrue();
        assertThat(at(morning, "2026-12-07T07:59:59Z")).isTrue();
        assertThat(at(morning, "2026-12-07T08:00:00Z")).isFalse();
        // Sunday
        assertThat(at(morning, "2026-12-06T06:00:00Z")).isFalse();
        // summer time (UTC+2): 06:00 Berlin is 04:00 UTC
        assertThat(at(morning, "2026-06-01T04:00:00Z")).isTrue();
        assertThat(at(morning, "2026-06-01T03:59:00Z")).isFalse();
    }

    @Test
    void overnightWindowsBelongToTheDayTheyStart() {
        Schedule friday = window(22 * 60, 2 * 60, DayOfWeek.FRIDAY);
        assertThat(at(friday, "2026-12-11T21:00:00Z")).isTrue(); // Fri 22:00
        assertThat(at(friday, "2026-12-12T00:30:00Z")).isTrue(); // Sat 01:30
        assertThat(at(friday, "2026-12-12T01:00:00Z")).isFalse(); // Sat 02:00
        assertThat(at(friday, "2026-12-12T21:30:00Z")).isFalse(); // Sat 22:30
    }

    @Test
    void endOfDayIs2400() {
        Schedule evening = window(20 * 60, Schedule.END_OF_DAY, DayOfWeek.SUNDAY);
        assertThat(at(evening, "2026-12-06T22:59:59Z")).isTrue(); // Sun 23:59:59
        assertThat(at(evening, "2026-12-06T23:00:00Z")).isFalse(); // Mon 00:00
    }

    @Test
    void springForwardBoundaryInTheGapMovesToTheFirstInstantAfterIt() {
        // Sunday 29 March 2026: 02:00 CET jumps to 03:00 CEST (01:00 UTC)
        Schedule fromHalfPastTwo = window(2 * 60 + 30, 4 * 60);
        assertThat(at(fromHalfPastTwo, "2026-03-29T00:59:59Z")).isFalse(); // 01:59:59 CET
        assertThat(at(fromHalfPastTwo, "2026-03-29T01:00:00Z")).isTrue(); // 03:00 CEST, first instant after the gap
        assertThat(at(fromHalfPastTwo, "2026-03-29T01:59:59Z")).isTrue(); // 03:59:59 CEST
        assertThat(at(fromHalfPastTwo, "2026-03-29T02:00:00Z")).isFalse(); // 04:00 CEST

        Schedule untilHalfPastTwo = window(60, 2 * 60 + 30);
        assertThat(at(untilHalfPastTwo, "2026-03-29T00:59:59Z")).isTrue(); // 01:59:59 CET
        assertThat(at(untilHalfPastTwo, "2026-03-29T01:00:00Z")).isFalse(); // 03:00 CEST: the end is past
    }

    @Test
    void theRepeatedHourCountsTwice() {
        // Sunday 25 October 2026: 03:00 CEST goes back to 02:00 CET (01:00 UTC)
        Schedule twoToThree = window(2 * 60, 3 * 60, DayOfWeek.SUNDAY);
        assertThat(at(twoToThree, "2026-10-24T23:59:59Z")).isFalse(); // 01:59:59 CEST
        assertThat(at(twoToThree, "2026-10-25T00:00:00Z")).isTrue(); // 02:00 CEST, first occurrence
        assertThat(at(twoToThree, "2026-10-25T00:59:59Z")).isTrue();
        assertThat(at(twoToThree, "2026-10-25T01:00:00Z")).isTrue(); // 02:00 CET, second occurrence
        assertThat(at(twoToThree, "2026-10-25T01:59:59Z")).isTrue();
        assertThat(at(twoToThree, "2026-10-25T02:00:00Z")).isFalse(); // 03:00 CET
    }

    @Test
    void dateRangeIsInclusiveAndInLocalDays() {
        Schedule christmas = new Schedule(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 26), Set.of(), null, null);
        assertThat(at(christmas, "2026-12-23T22:59:59Z")).isFalse(); // 23 Dec 23:59:59 Berlin
        assertThat(at(christmas, "2026-12-23T23:00:00Z")).isTrue(); // 24 Dec 00:00 Berlin
        assertThat(at(christmas, "2026-12-26T22:59:59Z")).isTrue();
        assertThat(at(christmas, "2026-12-26T23:00:00Z")).isFalse();
        // an overnight window on the last day still runs into the next morning
        Schedule nights = new Schedule(null, LocalDate.of(2026, 12, 24), Set.of(), 22 * 60, 2 * 60);
        assertThat(at(nights, "2026-12-25T00:30:00Z")).isTrue(); // 25 Dec 01:30, started on the 24th
        assertThat(at(nights, "2026-12-25T21:30:00Z")).isFalse(); // 25 Dec 22:30
    }

    @Test
    void jsonRoundTripAndStrictParsing() {
        Schedule schedule = parse("{\"from\":\"2026-12-24\",\"until\":\"2026-12-26\",\"days\":[\"SAT\",\"MON\"],"
                + "\"start\":\"06:00\",\"end\":\"24:00\"}", new ArrayList<>());
        assertThat(schedule).isEqualTo(new Schedule(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 26),
                EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.SATURDAY), 360, 1440));
        assertThat(schedule.toJson().toString()).isEqualTo("{\"from\":\"2026-12-24\",\"until\":\"2026-12-26\","
                + "\"days\":[\"MON\",\"SAT\"],\"start\":\"06:00\",\"end\":\"24:00\"}");
        assertThat(parse("null", new ArrayList<>())).isEqualTo(Schedule.ALWAYS);

        assertThat(problems("{\"start\":\"06:00\"}")).containsExactly("schedule.end: start and end only together");
        assertThat(problems("{\"start\":\"06:00\",\"end\":\"06:00\"}")).containsExactly("schedule.end: must differ from start");
        assertThat(problems("{\"start\":\"24:00\",\"end\":\"06:00\"}"))
                .containsExactly("schedule.start: 24:00 is only allowed as an end");
        assertThat(problems("{\"start\":\"6:00\",\"end\":\"25:00\"}"))
                .containsExactly("schedule.start: must be HH:mm", "schedule.end: must be HH:mm or 24:00");
        assertThat(problems("{\"from\":\"2026-12-26\",\"until\":\"2026-12-24\"}"))
                .containsExactly("schedule.until: must not be before from");
        assertThat(problems("{\"from\":\"2026-02-30\"}")).containsExactly("schedule.from: must be a date YYYY-MM-DD");
        assertThat(problems("{\"days\":[\"MON\",\"MON\"]}")).containsExactly("schedule.days: must be distinct values of MON..SUN");
        assertThat(problems("{\"days\":[\"Montag\"]}")).containsExactly("schedule.days: must be distinct values of MON..SUN");
        assertThat(problems("{\"cron\":\"* * * * *\"}")).containsExactly("schedule.cron: unknown key");
        assertThat(problems("[]")).containsExactly("schedule: must be an object {from, until, days, start, end} or null");
    }

    @Test
    void theRecordRefusesInvalidWindows() {
        assertThatThrownBy(() -> new Schedule(null, null, Set.of(), 60, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Schedule(null, null, Set.of(), 60, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Schedule(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 1, 1), Set.of(), null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Schedule.parseDays("MON,FRI")).containsExactlyInAnyOrder(DayOfWeek.MONDAY, DayOfWeek.FRIDAY);
        assertThat(Schedule.parseDays("")).isEmpty();
    }

    private static Schedule parse(String json, List<String> problems) {
        try (JsonReader reader = Json.createReader(new StringReader(json))) {
            JsonValue value = reader.readValue();
            return Schedule.parse(value, "schedule", problems);
        }
    }

    private static List<String> problems(String json) {
        List<String> problems = new ArrayList<>();
        assertThat(parse(json, problems)).isNull();
        return problems;
    }
}
