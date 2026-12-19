package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/**
 * M9 adversary (MINOR): {@code RECURRENCE-ID;RANGE=THISANDFUTURE} (RFC 5545 3.8.4.4, written by Apple Calendar
 * clients for "change all future events") is silently treated as a single-occurrence override: the following
 * occurrences keep the old time and title, and no feed problem tells the user. Expected: the change applies to this
 * and all later occurrences (or, at the least, a {@code FeedProblem} reports the unsupported RANGE).
 */
class M9ThisAndFutureAdversaryTest {

    @Test
    void thisAndFutureMovesAllLaterOccurrencesOrIsReported() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        String ics = String.join("\r\n", "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//T//EN",
                "BEGIN:VEVENT", "UID:t1", "SUMMARY:Chor", "DTSTART;TZID=Europe/Berlin:20270316T090000",
                "DURATION:PT1H", "RRULE:FREQ=WEEKLY;COUNT=4", "END:VEVENT",
                "BEGIN:VEVENT", "UID:t1", "SUMMARY:Chor (neu)",
                "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20270323T090000",
                "DTSTART;TZID=Europe/Berlin:20270323T110000", "DURATION:PT1H", "END:VEVENT",
                "END:VCALENDAR", "");
        CalendarSnapshot snapshot = CalendarExpander.expand("c", ics,
                new ExpansionWindow(LocalDate.of(2027, 3, 15), LocalDate.of(2027, 4, 15), berlin),
                Instant.parse("2027-03-01T00:00:00Z"));

        boolean reported = snapshot.problems().stream().anyMatch(p -> p.message().contains("THISANDFUTURE"));
        boolean applied = snapshot.events().stream()
                .filter(e -> e.start().toLocalDate().isAfter(LocalDate.of(2027, 3, 23)))
                .allMatch(e -> e.start().toLocalTime().equals(LocalTime.of(11, 0)));
        assertThat(applied || reported)
                .as("later occurrences moved to 11:00 or the RANGE reported; events: %s", snapshot.events())
                .isTrue();
    }
}
