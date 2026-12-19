package dev.inkboard.weather.sun;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Meeus ch. 49 phase instants against the published table of 2026 and 2027 (USNO "Phases of the Moon", UTC, to
 * the minute; the same values as timeanddate.com and an independent ELP-based ephemeris). Required: ±1 h; the
 * implementation is within about 15 s; the test allows 2 min.
 */
class LunarPhasesTest {

    private static final List<String> FULL_MOONS = List.of(
            "2026-01-03T10:03Z", "2026-02-01T22:09Z", "2026-03-03T11:38Z", "2026-04-02T02:12Z",
            "2026-05-01T17:23Z", "2026-05-31T08:45Z", "2026-06-29T23:57Z", "2026-07-29T14:36Z",
            "2026-08-28T04:18Z", "2026-09-26T16:49Z", "2026-10-26T04:12Z", "2026-11-24T14:53Z",
            "2026-12-24T01:28Z", "2027-01-22T12:17Z", "2027-02-20T23:24Z", "2027-03-22T10:44Z",
            "2027-04-20T22:27Z", "2027-05-20T10:59Z", "2027-06-19T00:44Z", "2027-07-18T15:45Z",
            "2027-08-17T07:29Z", "2027-09-15T23:03Z", "2027-10-15T13:47Z", "2027-11-14T03:26Z",
            "2027-12-13T16:09Z");

    private static final List<String> NEW_MOONS = List.of(
            "2026-01-18T19:52Z", "2026-02-17T12:01Z", "2026-03-19T01:23Z", "2026-04-17T11:52Z",
            "2026-05-16T20:01Z", "2026-06-15T02:54Z", "2026-07-14T09:44Z", "2026-08-12T17:37Z",
            "2026-09-11T03:27Z", "2026-10-10T15:50Z", "2026-11-09T07:02Z", "2026-12-09T00:52Z",
            "2027-01-07T20:24Z", "2027-02-06T15:56Z", "2027-03-08T09:29Z", "2027-04-06T23:51Z",
            "2027-05-06T10:59Z", "2027-06-04T19:40Z", "2027-07-04T03:02Z", "2027-08-02T10:05Z",
            "2027-08-31T17:41Z", "2027-09-30T02:36Z", "2027-10-29T13:36Z", "2027-11-28T03:24Z",
            "2027-12-27T20:12Z");

    private static final Duration TOLERANCE = Duration.ofMinutes(2);

    @Test
    void everyFullMoonOf2026And2027() {
        assertSequence(LunarPhases.Phase.FULL, FULL_MOONS);
    }

    @Test
    void everyNewMoonOf2026And2027() {
        assertSequence(LunarPhases.Phase.NEW, NEW_MOONS);
    }

    @Test
    void quartersOfDecember2026() {
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        assertNear(LunarPhases.next(LunarPhases.Phase.FIRST_QUARTER, from), "2026-12-17T05:43Z");
        assertNear(LunarPhases.next(LunarPhases.Phase.LAST_QUARTER, from), "2026-12-01T06:09Z");
        assertNear(LunarPhases.next(LunarPhases.Phase.LAST_QUARTER, Instant.parse("2026-12-02T00:00:00Z")),
                "2026-12-30T18:59Z");
    }

    @Test
    void nextIsStrictlyAfterAndPreviousIsAtOrBefore() {
        Instant full = LunarPhases.next(LunarPhases.Phase.FULL, Instant.parse("2026-12-20T00:00:00Z"));
        assertThat(LunarPhases.next(LunarPhases.Phase.FULL, full)).isAfter(full.plus(Duration.ofDays(29)));
        assertThat(LunarPhases.next(LunarPhases.Phase.FULL, full.minusMillis(1))).isEqualTo(full);
        assertThat(LunarPhases.previous(LunarPhases.Phase.FULL, full)).isEqualTo(full);
        assertThat(LunarPhases.previous(LunarPhases.Phase.FULL, full.minusMillis(1)))
                .isBefore(full.minus(Duration.ofDays(29)));
    }

    private static void assertSequence(LunarPhases.Phase phase, List<String> expected) {
        List<Instant> actual = new ArrayList<>();
        Instant cursor = Instant.parse("2026-01-01T00:00:00Z");
        for (int i = 0; i < expected.size(); i++) {
            cursor = LunarPhases.next(phase, cursor);
            actual.add(cursor);
        }
        for (int i = 0; i < expected.size(); i++) {
            assertNear(actual.get(i), expected.get(i));
        }
        assertThat(LunarPhases.next(phase, cursor)).isAfter(Instant.parse("2028-01-01T00:00:00Z"));
    }

    private static void assertNear(Instant actual, String expected) {
        Instant reference = Instant.parse(expected.replace("Z", ":00Z"));
        assertThat(Duration.between(reference, actual).abs()).as("%s vs %s", actual, expected)
                .isLessThanOrEqualTo(TOLERANCE);
    }
}
