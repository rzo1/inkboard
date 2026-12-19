package dev.inkboard.calendar.ical;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** RECURRENCE-ID;RANGE=THISANDFUTURE and cancelled series with overrides. */
class ThisAndFutureTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private static CalendarSnapshot expand(LocalDate from, LocalDate to, String... lines) {
        List<String> all = new ArrayList<>(List.of("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//T//EN"));
        all.addAll(List.of(lines));
        all.add("END:VCALENDAR");
        all.add("");
        return CalendarExpander.expand("c", String.join("\r\n", all), new ExpansionWindow(from, to, BERLIN),
                Instant.parse("2027-03-01T00:00:00Z"));
    }

    private static List<String> starts(CalendarSnapshot snapshot) {
        return snapshot.events().stream().map(e -> e.start().toLocalDateTime() + " " + e.title()
                + " " + e.end().toLocalTime()).toList();
    }

    private static final String[] MASTER = {"BEGIN:VEVENT", "UID:t1", "SUMMARY:Chor",
            "DTSTART;TZID=Europe/Berlin:20270316T090000", "DURATION:PT1H", "RRULE:FREQ=WEEKLY;COUNT=5", "END:VEVENT"};

    private static String[] with(String[] master, String... more) {
        List<String> all = new ArrayList<>(List.of(master));
        all.addAll(List.of(more));
        return all.toArray(String[]::new);
    }

    @Test
    void laterOccurrencesMoveInWallTimeAcrossDstAndTakeTheNewTitleAndLength() {
        CalendarSnapshot snapshot = expand(LocalDate.of(2027, 3, 15), LocalDate.of(2027, 4, 30), with(MASTER,
                "BEGIN:VEVENT", "UID:t1", "SUMMARY:Chor (neu)",
                "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20270323T090000",
                "DTSTART;TZID=Europe/Berlin:20270323T110000", "DURATION:PT2H", "END:VEVENT"));
        assertThat(starts(snapshot)).containsExactly(
                "2027-03-16T09:00 Chor 10:00",
                "2027-03-23T11:00 Chor (neu) 13:00",
                "2027-03-30T11:00 Chor (neu) 13:00", // after the DST change: still 11:00 wall time
                "2027-04-06T11:00 Chor (neu) 13:00",
                "2027-04-13T11:00 Chor (neu) 13:00");
        assertThat(snapshot.problems()).isEmpty();
    }

    @Test
    void aSingleOverrideOfALaterOccurrenceStillWinsAndALaterRangeTakesOver() {
        CalendarSnapshot snapshot = expand(LocalDate.of(2027, 3, 15), LocalDate.of(2027, 4, 30), with(MASTER,
                "BEGIN:VEVENT", "UID:t1", "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20270323T090000",
                "DTSTART;TZID=Europe/Berlin:20270323T110000", "DURATION:PT1H", "END:VEVENT",
                "BEGIN:VEVENT", "UID:t1", "SUMMARY:Probe", "RECURRENCE-ID;TZID=Europe/Berlin:20270330T090000",
                "DTSTART;TZID=Europe/Berlin:20270330T180000", "DURATION:PT1H", "END:VEVENT",
                "BEGIN:VEVENT", "UID:t1", "SUMMARY:Chor spät",
                "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20270406T090000",
                "DTSTART;TZID=Europe/Berlin:20270406T200000", "DURATION:PT1H", "END:VEVENT"));
        assertThat(starts(snapshot)).containsExactly(
                "2027-03-16T09:00 Chor 10:00",
                "2027-03-23T11:00 Chor 12:00",
                "2027-03-30T18:00 Probe 19:00",
                "2027-04-06T20:00 Chor spät 21:00",
                "2027-04-13T20:00 Chor spät 21:00");
    }

    @Test
    void aCancelledRangeEndsTheSeries() {
        CalendarSnapshot snapshot = expand(LocalDate.of(2027, 3, 15), LocalDate.of(2027, 4, 30), with(MASTER,
                "BEGIN:VEVENT", "UID:t1", "STATUS:CANCELLED",
                "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20270330T090000",
                "DTSTART;TZID=Europe/Berlin:20270330T090000", "DURATION:PT1H", "END:VEVENT"));
        assertThat(starts(snapshot)).containsExactly("2027-03-16T09:00 Chor 10:00", "2027-03-23T09:00 Chor 10:00");
    }

    @Test
    void anOccurrenceBeforeTheWindowCanBeMovedIntoIt() {
        // the range moves the Tuesday occurrences to Thursday: Tuesday 23 March (before the window) shows on the 25th
        CalendarSnapshot snapshot = expand(LocalDate.of(2027, 3, 25), LocalDate.of(2027, 3, 26), with(MASTER,
                "BEGIN:VEVENT", "UID:t1", "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20270316T090000",
                "DTSTART;TZID=Europe/Berlin:20270318T090000", "DURATION:PT1H", "END:VEVENT"));
        assertThat(starts(snapshot)).containsExactly("2027-03-25T09:00 Chor 10:00");
    }

    @Test
    void allDaySeriesMoveByDays() {
        CalendarSnapshot snapshot = expand(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31),
                "BEGIN:VEVENT", "UID:a1", "SUMMARY:Müll", "DTSTART;VALUE=DATE:20270301", "RRULE:FREQ=WEEKLY;COUNT=4",
                "END:VEVENT",
                "BEGIN:VEVENT", "UID:a1", "SUMMARY:Müll (Di)", "RECURRENCE-ID;RANGE=THISANDFUTURE;VALUE=DATE:20270308",
                "DTSTART;VALUE=DATE:20270309", "END:VEVENT");
        assertThat(snapshot.events()).extracting(e -> e.start().toLocalDate() + " " + e.title())
                .containsExactly("2027-03-01 Müll", "2027-03-09 Müll (Di)", "2027-03-16 Müll (Di)",
                        "2027-03-23 Müll (Di)");
        assertThat(snapshot.events()).allMatch(CalendarEvent::allDay);
    }

    @Test
    void aChangeBetweenAllDayAndTimedAppliesToItsOccurrenceOnlyAndIsReported() {
        CalendarSnapshot snapshot = expand(LocalDate.of(2027, 3, 15), LocalDate.of(2027, 4, 30), with(MASTER,
                "BEGIN:VEVENT", "UID:t1", "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20270323T090000",
                "DTSTART;VALUE=DATE:20270323", "END:VEVENT"));
        assertThat(snapshot.events()).hasSize(5);
        assertThat(snapshot.problems()).anyMatch(p -> p.message().contains("THISANDFUTURE"));
    }

    @Test
    void aCancelledSeriesTakesItsOverridesWithIt() {
        CalendarSnapshot snapshot = expand(LocalDate.of(2027, 3, 15), LocalDate.of(2027, 4, 30),
                "BEGIN:VEVENT", "UID:t1", "SUMMARY:Chor", "STATUS:CANCELLED",
                "DTSTART;TZID=Europe/Berlin:20270316T090000", "DURATION:PT1H", "RRULE:FREQ=WEEKLY;COUNT=5",
                "END:VEVENT",
                "BEGIN:VEVENT", "UID:t1", "SUMMARY:Chor", "STATUS:CONFIRMED",
                "RECURRENCE-ID;TZID=Europe/Berlin:20270323T090000",
                "DTSTART;TZID=Europe/Berlin:20270323T110000", "DURATION:PT1H", "END:VEVENT");
        assertThat(snapshot.events()).isEmpty();
    }

    @Test
    void anOverrideWithoutItsSeriesIsStillShown() {
        CalendarSnapshot snapshot = expand(LocalDate.of(2027, 3, 15), LocalDate.of(2027, 4, 30),
                "BEGIN:VEVENT", "UID:t1", "SUMMARY:Chor", "RECURRENCE-ID;TZID=Europe/Berlin:20270323T090000",
                "DTSTART;TZID=Europe/Berlin:20270323T110000", "DURATION:PT1H", "END:VEVENT");
        assertThat(snapshot.events()).hasSize(1);
    }
}
