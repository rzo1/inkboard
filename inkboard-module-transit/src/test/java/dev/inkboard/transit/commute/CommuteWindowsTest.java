package dev.inkboard.transit.commute;

import dev.inkboard.transit.model.DepartureFilter;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;

import static dev.inkboard.transit.TestSupport.BERLIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommuteWindowsTest {

    static Commute commute(Duration lead, DisplayWindow... windows) {
        return new Commute("c1", "Arbeit", List.of("p1"), "efa-bw", "de:08125:1438", DepartureFilter.NONE, 7, 4,
                List.of(windows), lead);
    }

    /** Local Berlin time to instant. */
    static Instant at(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(BERLIN).toInstant();
    }

    static final DisplayWindow MORNING = DisplayWindow.of(DisplayWindow.WORKDAYS, "06:30", "08:00");
    static final DisplayWindow NOON = DisplayWindow.of(DisplayWindow.WORKDAYS, "12:30", "13:30");

    @Nested
    class Weekdays {
        final Commute c = commute(Duration.ofMinutes(15), MORNING, NOON);

        @Test
        void activeInsideWindowStartInclusiveEndExclusive() {
            // 2026-12-07 is a Monday
            assertThat(CommuteWindows.isActive(c, at("2026-12-07T06:29:59"), BERLIN)).isFalse();
            assertThat(CommuteWindows.isActive(c, at("2026-12-07T06:30:00"), BERLIN)).isTrue();
            assertThat(CommuteWindows.isActive(c, at("2026-12-07T07:59:59"), BERLIN)).isTrue();
            assertThat(CommuteWindows.isActive(c, at("2026-12-07T08:00:00"), BERLIN)).isFalse();
            assertThat(CommuteWindows.isActive(c, at("2026-12-07T13:00:00"), BERLIN)).isTrue();
            assertThat(CommuteWindows.isActive(c, at("2026-12-12T07:00:00"), BERLIN)).as("Saturday").isFalse();
        }

        @Test
        void fetchOnlyInsideWindowOrLeadTime() {
            assertThat(CommuteWindows.shouldFetch(c, at("2026-12-07T06:14:59"), BERLIN)).isFalse();
            assertThat(CommuteWindows.shouldFetch(c, at("2026-12-07T06:15:00"), BERLIN)).isTrue();
            assertThat(CommuteWindows.shouldFetch(c, at("2026-12-07T07:30:00"), BERLIN)).isTrue();
            assertThat(CommuteWindows.shouldFetch(c, at("2026-12-07T08:00:00"), BERLIN)).isFalse();
            assertThat(CommuteWindows.shouldFetch(c, at("2026-12-07T12:20:00"), BERLIN)).isTrue();
            assertThat(CommuteWindows.shouldFetch(c, at("2026-12-07T03:00:00"), BERLIN)).isFalse();
            assertThat(CommuteWindows.shouldFetch(c, at("2026-12-13T06:20:00"), BERLIN)).as("Sunday").isFalse();
        }

        @Test
        void nextWindowStart() {
            assertThat(CommuteWindows.nextWindowStart(c, at("2026-12-12T09:00:00"), BERLIN))
                    .contains(ZonedDateTime.of(2026, 12, 14, 6, 30, 0, 0, BERLIN));
            assertThat(CommuteWindows.nextWindowStart(c, at("2026-12-07T07:00:00"), BERLIN))
                    .as("active now: next is the noon window")
                    .contains(ZonedDateTime.of(2026, 12, 7, 12, 30, 0, 0, BERLIN));
            assertThat(CommuteWindows.nextWindowStart(c, at("2026-12-07T06:30:00"), BERLIN))
                    .as("strictly after now")
                    .contains(ZonedDateTime.of(2026, 12, 7, 12, 30, 0, 0, BERLIN));
            assertThat(CommuteWindows.nextWindowStart(c, at("2026-12-11T14:00:00"), BERLIN))
                    .as("Friday afternoon -> Monday")
                    .contains(ZonedDateTime.of(2026, 12, 14, 6, 30, 0, 0, BERLIN));
        }

        @Test
        void nextBoundary() {
            assertThat(CommuteWindows.nextBoundary(c, at("2026-12-07T05:00:00"), BERLIN))
                    .contains(at("2026-12-07T06:15:00"));
            assertThat(CommuteWindows.nextBoundary(c, at("2026-12-07T06:20:00"), BERLIN))
                    .contains(at("2026-12-07T06:30:00"));
            assertThat(CommuteWindows.nextBoundary(c, at("2026-12-07T06:30:00"), BERLIN))
                    .contains(at("2026-12-07T08:00:00"));
        }
    }

    @Nested
    class Midnight {
        final DisplayWindow fridayNight = DisplayWindow.of(Set.of(DayOfWeek.FRIDAY), "22:00", "01:00");
        final Commute c = commute(Duration.ofMinutes(30), fridayNight);

        @Test
        void windowStartingFridayRunsIntoSaturday() {
            assertThat(fridayNight.crossesMidnight()).isTrue();
            assertThat(CommuteWindows.isActive(c, at("2026-12-11T21:59:00"), BERLIN)).isFalse();
            assertThat(CommuteWindows.isActive(c, at("2026-12-11T22:00:00"), BERLIN)).isTrue();
            assertThat(CommuteWindows.isActive(c, at("2026-12-12T00:30:00"), BERLIN)).isTrue();
            assertThat(CommuteWindows.isActive(c, at("2026-12-12T01:00:00"), BERLIN)).isFalse();
            assertThat(CommuteWindows.isActive(c, at("2026-12-12T22:30:00"), BERLIN)).as("Saturday evening").isFalse();
            assertThat(CommuteWindows.isActive(c, at("2026-12-11T00:30:00"), BERLIN)).as("Thursday night").isFalse();
        }

        @Test
        void activeOccurrenceSpansBothDays() {
            WindowOccurrence o = CommuteWindows.activeOccurrence(c, at("2026-12-12T00:30:00"), BERLIN).orElseThrow();
            assertThat(o.start()).isEqualTo(at("2026-12-11T22:00:00"));
            assertThat(o.end()).isEqualTo(at("2026-12-12T01:00:00"));
        }

        @Test
        void leadTimeBeforeMidnightForAWindowAfterMidnight() {
            Commute early = commute(Duration.ofMinutes(30),
                    DisplayWindow.of(Set.of(DayOfWeek.MONDAY), "00:10", "01:00"));
            assertThat(CommuteWindows.shouldFetch(early, at("2026-12-13T23:39:00"), BERLIN)).isFalse();
            assertThat(CommuteWindows.shouldFetch(early, at("2026-12-13T23:40:00"), BERLIN)).as("Sunday 23:40").isTrue();
            assertThat(CommuteWindows.isActive(early, at("2026-12-13T23:40:00"), BERLIN)).isFalse();
        }
    }

    @Nested
    class EmptyAndInvalid {

        @Test
        void emptyWeekdaySetNeverOccurs() {
            Commute c = commute(Duration.ofMinutes(30), new DisplayWindow(Set.of(), MORNING.start(), MORNING.end()));
            assertThat(CommuteWindows.isActive(c, at("2026-12-07T07:00:00"), BERLIN)).isFalse();
            assertThat(CommuteWindows.shouldFetch(c, at("2026-12-07T07:00:00"), BERLIN)).isFalse();
            assertThat(CommuteWindows.nextWindowStart(c, at("2026-12-07T07:00:00"), BERLIN)).isEmpty();
            assertThat(CommuteWindows.nextBoundary(c, at("2026-12-07T07:00:00"), BERLIN)).isEmpty();
            assertThat(new DisplayWindow(null, MORNING.start(), MORNING.end()).days()).isEmpty();
        }

        @Test
        void noWindowsNeverOccurs() {
            Commute c = commute(Duration.ZERO);
            assertThat(CommuteWindows.shouldFetch(c, at("2026-12-07T07:00:00"), BERLIN)).isFalse();
            assertThat(CommuteWindows.nextWindowStart(c, at("2026-12-07T07:00:00"), BERLIN)).isEmpty();
        }

        @Test
        void invalidValuesAreRejected() {
            assertThatThrownBy(() -> DisplayWindow.of(DisplayWindow.WORKDAYS, "07:00", "07:00"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> commute(Duration.ofHours(13), MORNING))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> commute(Duration.ofMinutes(-1), MORNING))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Commute("c", "n", null, "p", "s", null, -1, 4, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Commute("c", "n", null, "p", "s", null, 5, 0, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
            Commute defaults = new Commute("c", "n", null, "p", "s", null, 5, 4, null, null);
            assertThat(defaults.personIds()).isEmpty();
            assertThat(defaults.filter()).isEqualTo(DepartureFilter.NONE);
            assertThat(defaults.leadTime()).isZero();
        }
    }

    /** Europe/Berlin: 2027-03-28 02:00 CET -> 03:00 CEST; 2026-10-25 03:00 CEST -> 02:00 CET. */
    @Nested
    class Dst {

        @Test
        void sameLocalWindowAcrossTheSpringChange() {
            Commute c = commute(Duration.ZERO, DisplayWindow.of(DisplayWindow.EVERY_DAY, "06:30", "08:00"));
            List<WindowOccurrence> o = CommuteWindows.occurrences(c, LocalDate.of(2027, 3, 27),
                    LocalDate.of(2027, 3, 28), BERLIN);
            assertThat(o).hasSize(2);
            assertThat(o.get(0).start()).isEqualTo(Instant.parse("2027-03-27T05:30:00Z"));
            assertThat(o.get(1).start()).isEqualTo(Instant.parse("2027-03-28T04:30:00Z"));
            assertThat(Duration.between(o.get(1).start(), o.get(1).end())).isEqualTo(Duration.ofMinutes(90));
            assertThat(CommuteWindows.isActive(c, Instant.parse("2027-03-28T04:45:00Z"), BERLIN)).isTrue();
            assertThat(CommuteWindows.isActive(c, Instant.parse("2027-03-28T05:45:00Z"), BERLIN))
                    .as("07:45 CEST").isTrue();
            assertThat(CommuteWindows.isActive(c, Instant.parse("2027-03-28T06:00:00Z"), BERLIN))
                    .as("08:00 CEST").isFalse();
        }

        @Test
        void windowStartingInTheSpringGapStartsAfterTheGap() {
            Commute c = commute(Duration.ZERO, DisplayWindow.of(DisplayWindow.EVERY_DAY, "02:15", "03:30"));
            WindowOccurrence o = CommuteWindows.occurrences(c, LocalDate.of(2027, 3, 28), LocalDate.of(2027, 3, 28),
                    BERLIN).getFirst();
            // 02:15 does not exist; wall-time semantics of the playlist (M5): the window starts at the first
            // instant after the gap, 03:00 CEST = 01:00Z (the pre-work moved it by the gap length to 03:15)
            assertThat(o.start()).isEqualTo(Instant.parse("2027-03-28T01:00:00Z"));
            assertThat(o.end()).isEqualTo(Instant.parse("2027-03-28T01:30:00Z"));
            assertThat(CommuteWindows.isActive(c, Instant.parse("2027-03-28T00:59:59Z"), BERLIN)).isFalse();
            assertThat(CommuteWindows.isActive(c, Instant.parse("2027-03-28T01:00:00Z"), BERLIN)).isTrue();
        }

        @Test
        void windowThatCollapsesInTheGapDoesNotOccur() {
            Commute c = commute(Duration.ZERO, DisplayWindow.of(DisplayWindow.EVERY_DAY, "02:30", "03:00"));
            assertThat(CommuteWindows.occurrences(c, LocalDate.of(2027, 3, 28), LocalDate.of(2027, 3, 28), BERLIN))
                    .isEmpty();
            assertThat(CommuteWindows.occurrences(c, LocalDate.of(2027, 3, 29), LocalDate.of(2027, 3, 29), BERLIN))
                    .hasSize(1);
        }

        /**
         * M5: wall-time semantics of the playlist ("the repeated hour counts twice"). The pre-work resolved the window
         * with the earlier offset as one interval 02:30 CEST - 03:30 CET, i.e. it was also active at 02:00-02:30 CET,
         * wall times before the window's start.
         */
        @Test
        void autumnRepeatedHourCountsTwice() {
            Commute c = commute(Duration.ZERO, DisplayWindow.of(DisplayWindow.EVERY_DAY, "02:30", "03:30"));
            List<WindowOccurrence> o = CommuteWindows.occurrences(c, LocalDate.of(2026, 10, 25),
                    LocalDate.of(2026, 10, 25), BERLIN);
            assertThat(o).hasSize(2);
            assertThat(o.get(0).start()).isEqualTo(Instant.parse("2026-10-25T00:30:00Z")); // 02:30 CEST
            assertThat(o.get(0).end()).isEqualTo(Instant.parse("2026-10-25T01:00:00Z"));   // 03:00 CEST = 02:00 CET
            assertThat(o.get(1).start()).isEqualTo(Instant.parse("2026-10-25T01:30:00Z")); // 02:30 CET
            assertThat(o.get(1).end()).isEqualTo(Instant.parse("2026-10-25T02:30:00Z"));   // 03:30 CET
            assertThat(CommuteWindows.isActive(c, Instant.parse("2026-10-25T00:30:00Z"), BERLIN))
                    .as("first 02:30 (CEST)").isTrue();
            assertThat(CommuteWindows.isActive(c, Instant.parse("2026-10-25T01:15:00Z"), BERLIN))
                    .as("02:15 CET, before the window's wall time").isFalse();
            assertThat(CommuteWindows.isActive(c, Instant.parse("2026-10-25T01:30:00Z"), BERLIN))
                    .as("second 02:30 (CET)").isTrue();
            // a window inside the repeated hour is active in both passes
            Commute inside = commute(Duration.ZERO, DisplayWindow.of(DisplayWindow.EVERY_DAY, "02:10", "02:40"));
            assertThat(CommuteWindows.isActive(inside, Instant.parse("2026-10-25T00:20:00Z"), BERLIN)).isTrue();
            assertThat(CommuteWindows.isActive(inside, Instant.parse("2026-10-25T01:20:00Z"), BERLIN)).isTrue();
            assertThat(CommuteWindows.isActive(inside, Instant.parse("2026-10-25T00:50:00Z"), BERLIN)).isFalse();
        }

        @Test
        void endAt2400() {
            Commute c = commute(Duration.ZERO, DisplayWindow.of(Set.of(DayOfWeek.MONDAY), "22:00", "24:00"));
            // Monday 2026-12-07 23:59 CET active, Tuesday 00:00 not
            assertThat(CommuteWindows.isActive(c, Instant.parse("2026-12-07T22:59:00Z"), BERLIN)).isTrue();
            assertThat(CommuteWindows.isActive(c, Instant.parse("2026-12-07T23:00:00Z"), BERLIN)).isFalse();
            Commute allDay = commute(Duration.ZERO, DisplayWindow.ofMinutes(Set.of(DayOfWeek.MONDAY), 0, 1440));
            assertThat(CommuteWindows.isActive(allDay, Instant.parse("2026-12-06T23:00:00Z"), BERLIN)).isTrue();
            assertThat(CommuteWindows.isActive(allDay, Instant.parse("2026-12-07T22:59:59Z"), BERLIN)).isTrue();
            assertThat(CommuteWindows.isActive(allDay, Instant.parse("2026-12-07T23:00:00Z"), BERLIN)).isFalse();
            assertThat(allDay.windows().getFirst().endMinute()).isEqualTo(1440);
        }

        @Test
        void morningWindowAroundTheAutumnChange() {
            Commute c = commute(Duration.ofMinutes(10), MORNING);
            // Saturday 2026-10-24 09:00 CEST -> next window Monday 2026-10-26 06:30 CET = 05:30Z
            assertThat(CommuteWindows.nextWindowStart(c, Instant.parse("2026-10-24T07:00:00Z"), BERLIN)
                    .map(ZonedDateTime::toInstant)).contains(Instant.parse("2026-10-26T05:30:00Z"));
            assertThat(CommuteWindows.shouldFetch(c, Instant.parse("2026-10-26T05:20:00Z"), BERLIN)).isTrue();
            assertThat(CommuteWindows.shouldFetch(c, Instant.parse("2026-10-26T04:25:00Z"), BERLIN))
                    .as("05:25 CET (would be 06:25 with the summer offset)").isFalse();
        }

        @Test
        void midnightWindowAcrossTheSpringChange() {
            // Saturday 23:00 CET -> Sunday 01:30 CET (before the gap): 2.5 h
            Commute c = commute(Duration.ZERO, DisplayWindow.of(Set.of(DayOfWeek.SATURDAY), "23:00", "01:30"));
            WindowOccurrence o = CommuteWindows.occurrences(c, LocalDate.of(2027, 3, 27), LocalDate.of(2027, 3, 27),
                    BERLIN).getFirst();
            assertThat(Duration.between(o.start(), o.end())).isEqualTo(Duration.ofMinutes(150));
            // Saturday 23:00 CET (22:00Z) -> Sunday 03:30 CEST (01:30Z): 4.5 h on the wall clock, 3.5 h real time
            Commute longer = commute(Duration.ZERO, DisplayWindow.of(Set.of(DayOfWeek.SATURDAY), "23:00", "03:30"));
            WindowOccurrence l = CommuteWindows.occurrences(longer, LocalDate.of(2027, 3, 27),
                    LocalDate.of(2027, 3, 27), BERLIN).getFirst();
            assertThat(l.start()).isEqualTo(Instant.parse("2027-03-27T22:00:00Z"));
            assertThat(l.end()).isEqualTo(Instant.parse("2027-03-28T01:30:00Z"));
        }
    }

    @Test
    void labels() {
        ZonedDateTime monday = ZonedDateTime.of(2026, 12, 14, 6, 30, 0, 0, BERLIN);
        assertThat(WindowLabels.compact(monday, java.util.Locale.GERMAN)).isEqualTo("Mo 06:30");
        assertThat(WindowLabels.compact(monday, java.util.Locale.GERMANY)).isEqualTo("Mo 06:30");
        assertThat(WindowLabels.compact(monday.plusDays(2), java.util.Locale.ENGLISH)).isEqualTo("Wed 06:30");
        assertThat(WindowLabels.compact(monday.plusDays(6), java.util.Locale.GERMAN)).isEqualTo("So 06:30");
        assertThat(WindowLabels.compact(monday, null)).isEqualTo("Mon 06:30");
    }
}
