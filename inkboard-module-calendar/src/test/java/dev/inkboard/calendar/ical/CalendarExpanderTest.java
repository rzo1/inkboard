package dev.inkboard.calendar.ical;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarPayload;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.FeedProblem;
import dev.inkboard.calendar.model.PayloadDocument;
import dev.inkboard.calendar.model.RecurrenceInfo;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Edge cases of the expansion with small inline documents. */
class CalendarExpanderTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Instant FETCHED = Instant.parse("2026-12-06T10:00:00Z");
    private static final ExpansionWindow DECEMBER = new ExpansionWindow(LocalDate.of(2026, 12, 1),
            LocalDate.of(2027, 1, 1), BERLIN);

    private static String calendar(String... eventLines) {
        return "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Test//EN\r\n" + String.join("\r\n", eventLines)
                + "\r\nEND:VCALENDAR\r\n";
    }

    private static CalendarSnapshot expand(String ics, ExpansionWindow window) {
        return CalendarExpander.expand("cal", ics, window, FETCHED);
    }

    private static CalendarSnapshot expand(String ics) {
        return expand(ics, DECEMBER);
    }

    @Test
    void dtstartIsTheFirstOccurrenceEvenIfTheRuleDoesNotMatchIt() {
        // Wednesday DTSTART, rule only for Mondays
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:a", "SUMMARY:A",
                "DTSTART;TZID=Europe/Berlin:20261202T100000", "DTEND;TZID=Europe/Berlin:20261202T110000",
                "RRULE:FREQ=WEEKLY;BYDAY=MO;COUNT=2", "END:VEVENT"));

        assertThat(snapshot.events()).extracting(e -> e.start().toLocalDate())
                .containsExactly(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 7));
    }

    @Test
    void rdatePeriodsKeepTheirOwnEndInBothForms() {
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:p", "SUMMARY:P",
                "DTSTART:20261202T100000Z", "DURATION:PT1H",
                "RDATE;VALUE=PERIOD:20261203T100000Z/20261203T150000Z,20261204T100000Z/PT2H30M",
                "RDATE:20261205T100000Z", "END:VEVENT"));

        assertThat(snapshot.events()).extracting(e -> e.end().toInstant()).containsExactly(
                Instant.parse("2026-12-02T11:00:00Z"), Instant.parse("2026-12-03T15:00:00Z"),
                Instant.parse("2026-12-04T12:30:00Z"), Instant.parse("2026-12-05T11:00:00Z"));
    }

    @Test
    void floatingExdateAndRecurrenceIdOfAZonedSeriesUseTheSeriesZone() {
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:z", "SUMMARY:Z",
                "DTSTART;TZID=America/New_York:20261201T100000", "DURATION:PT1H", "RRULE:FREQ=DAILY;COUNT=4",
                "EXDATE:20261202T100000", "END:VEVENT",
                "BEGIN:VEVENT", "UID:z", "SUMMARY:Moved", "RECURRENCE-ID:20261203T100000",
                "DTSTART;TZID=America/New_York:20261203T140000", "DURATION:PT1H", "END:VEVENT"));

        assertThat(snapshot.events()).extracting(e -> e.start().toInstant()).containsExactly(
                Instant.parse("2026-12-01T15:00:00Z"), Instant.parse("2026-12-03T19:00:00Z"),
                Instant.parse("2026-12-04T15:00:00Z"));
        assertThat(snapshot.events().get(1).recurrence().recurrenceId()).isEqualTo("2026-12-03T15:00:00Z");
    }

    @Test
    void highFrequencySeriesWithCountSkipsAheadAndKeepsCountingExactly() {
        // one occurrence per minute since 2026-12-01 00:00Z; COUNT=7200 ends 2026-12-05 23:59Z
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:m", "SUMMARY:M",
                "DTSTART:20261201T000000Z", "RRULE:FREQ=MINUTELY;COUNT=7200", "END:VEVENT"),
                ExpansionWindow.days(LocalDate.of(2026, 12, 5), 1, ZoneId.of("UTC")));

        assertThat(snapshot.events()).hasSize(CalendarExpander.MAX_OCCURRENCES_PER_SERIES); // capped per series
        assertThat(snapshot.events().getFirst().start().toInstant()).isEqualTo(Instant.parse("2026-12-05T00:00:00Z"));

        CalendarSnapshot after = expand(calendar("BEGIN:VEVENT", "UID:m", "SUMMARY:M",
                "DTSTART:20261201T000000Z", "RRULE:FREQ=MINUTELY;COUNT=7200", "END:VEVENT"),
                ExpansionWindow.days(LocalDate.of(2026, 12, 6), 1, ZoneId.of("UTC")));
        assertThat(after.events()).isEmpty();
    }

    @Test
    void dailySeriesFromDecadesAgoStillReachesTheWindow() {
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:d", "SUMMARY:D",
                "DTSTART;TZID=Europe/Berlin:19500101T080000", "DURATION:PT1H", "RRULE:FREQ=DAILY;BYDAY=MO",
                "END:VEVENT"));

        assertThat(snapshot.events()).extracting(e -> e.start().toLocalDate()).containsExactly(
                LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 21),
                LocalDate.of(2026, 12, 28));
        assertThat(snapshot.events()).allSatisfy(e -> assertThat(e.start().getHour()).isEqualTo(8));
    }

    @Test
    void rdatesAddOccurrencesInTheirOwnZone() {
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:r", "SUMMARY:R",
                "DTSTART;TZID=Europe/Berlin:20261203T090000", "DURATION:PT30M",
                "RDATE:20261210T120000Z,20261217T080000Z", "RDATE;TZID=America/New_York:20261220T030000",
                "END:VEVENT"));

        assertThat(snapshot.events()).extracting(e -> e.start().toInstant()).containsExactly(
                Instant.parse("2026-12-03T08:00:00Z"), Instant.parse("2026-12-10T12:00:00Z"),
                Instant.parse("2026-12-17T08:00:00Z"), Instant.parse("2026-12-20T08:00:00Z"));
        assertThat(snapshot.events()).allSatisfy(e -> {
            assertThat(e.recurrence().kind()).isEqualTo(RecurrenceInfo.Kind.OCCURRENCE);
            assertThat(java.time.Duration.between(e.start(), e.end())).hasMinutes(30);
        });
    }

    @Test
    void dateExdateRemovesTheWholeDayOfATimedSeries() {
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:d", "SUMMARY:D",
                "DTSTART;TZID=Europe/Berlin:20261201T200000", "RRULE:FREQ=DAILY;COUNT=3",
                "EXDATE;VALUE=DATE:20261202", "END:VEVENT"));

        assertThat(snapshot.events()).extracting(CalendarEvent::startDate)
                .containsExactly(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3));
    }

    @Test
    void floatingSeriesKeepsItsWallTimeAcrossDst() {
        ExpansionWindow autumn = new ExpansionWindow(LocalDate.of(2026, 10, 20), LocalDate.of(2026, 11, 1), BERLIN);
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:f", "SUMMARY:F",
                "DTSTART:20261021T090000", "DTEND:20261021T100000", "RRULE:FREQ=WEEKLY", "END:VEVENT"), autumn);

        assertThat(snapshot.events()).extracting(CalendarEvent::start).containsExactly(
                ZonedDateTime.of(2026, 10, 21, 9, 0, 0, 0, BERLIN),
                ZonedDateTime.of(2026, 10, 28, 9, 0, 0, 0, BERLIN));
    }

    @Test
    void untilAsDateOnATimedSeriesIncludesThatDay() {
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:u", "SUMMARY:U",
                "DTSTART;TZID=Europe/Berlin:20261201T180000", "RRULE:FREQ=DAILY;UNTIL=20261203", "END:VEVENT"));

        assertThat(snapshot.events()).hasSize(3);
    }

    @Test
    void lowercaseRuleIsAccepted() {
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:l", "SUMMARY:L",
                "DTSTART;TZID=Europe/Berlin:20261201T180000", "RRULE:freq=daily;count=2", "END:VEVENT"));

        assertThat(snapshot.events()).hasSize(2);
        assertThat(snapshot.problems()).isEmpty();
    }

    @Test
    void timedEventThatStartedBeforeTheWindowIsIncluded() {
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:long", "SUMMARY:Messe",
                "DTSTART;TZID=Europe/Berlin:20261130T090000", "DTEND;TZID=Europe/Berlin:20261202T170000",
                "END:VEVENT"));

        assertThat(snapshot.events()).singleElement().satisfies(e -> {
            assertThat(e.startDate()).isEqualTo(LocalDate.of(2026, 11, 30));
            assertThat(e.lastDay(BERLIN)).isEqualTo(LocalDate.of(2026, 12, 2));
        });
    }

    @Test
    void windowBoundsAreHalfOpen() {
        ExpansionWindow oneDay = ExpansionWindow.days(LocalDate.of(2026, 12, 10), 1, BERLIN);
        String ics = calendar(
                "BEGIN:VEVENT", "UID:ends-at-start", "DTSTART;TZID=Europe/Berlin:20261209T230000",
                "DTEND;TZID=Europe/Berlin:20261210T000000", "END:VEVENT",
                "BEGIN:VEVENT", "UID:zero-at-start", "DTSTART;TZID=Europe/Berlin:20261210T000000", "END:VEVENT",
                "BEGIN:VEVENT", "UID:starts-at-end", "DTSTART;TZID=Europe/Berlin:20261211T000000",
                "DTEND;TZID=Europe/Berlin:20261211T010000", "END:VEVENT");

        assertThat(expand(ics, oneDay).events()).extracting(CalendarEvent::uid).containsExactly("zero-at-start");
    }

    @Test
    void seriesWithTooManyOccurrencesIsCappedWithAProblem() {
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:m", "SUMMARY:M",
                "DTSTART:20261201T000000Z", "RRULE:FREQ=MINUTELY", "END:VEVENT"),
                ExpansionWindow.days(LocalDate.of(2026, 12, 1), 2, BERLIN));

        // the first occurrences inside the window are kept (not the ones of the margin before it)
        assertThat(snapshot.events()).hasSize(CalendarExpander.MAX_OCCURRENCES_PER_SERIES);
        assertThat(snapshot.events().getFirst().start().toInstant()).isEqualTo(Instant.parse("2026-12-01T00:00:00Z"));
        assertThat(snapshot.problems()).extracting(FeedProblem::message)
                .anySatisfy(m -> assertThat(m).contains("more than " + CalendarExpander.MAX_OCCURRENCES_PER_SERIES));
    }

    @Test
    void eventsWithoutUidGetAStableGeneratedOne() {
        String ics = calendar("BEGIN:VEVENT", "SUMMARY:Ohne UID", "DTSTART:20261205T100000Z", "END:VEVENT");

        String first = expand(ics).events().getFirst().uid();
        String second = expand(ics).events().getFirst().uid();

        assertThat(first).startsWith("generated-").isEqualTo(second);
    }

    @Test
    void theMasterWithTheHighestSequenceWins() {
        CalendarSnapshot snapshot = expand(calendar(
                "BEGIN:VEVENT", "UID:dup", "SEQUENCE:1", "SUMMARY:Neu", "DTSTART:20261205T100000Z", "END:VEVENT",
                "BEGIN:VEVENT", "UID:dup", "SEQUENCE:0", "SUMMARY:Alt", "DTSTART:20261204T100000Z", "END:VEVENT"));

        assertThat(snapshot.events()).extracting(CalendarEvent::title).containsExactly("Neu");
    }

    @Test
    void overridesInAnotherDocumentStillApply() {
        PayloadDocument master = new PayloadDocument("a.ics", "\"1\"", calendar("BEGIN:VEVENT", "UID:s",
                "SUMMARY:Serie", "DTSTART:20261201T100000Z", "RRULE:FREQ=DAILY;COUNT=3", "END:VEVENT"));
        PayloadDocument override = new PayloadDocument("b.ics", "\"2\"", calendar("BEGIN:VEVENT", "UID:s",
                "RECURRENCE-ID:20261202T100000Z", "SUMMARY:Verschoben", "DTSTART:20261202T150000Z", "END:VEVENT"));

        CalendarSnapshot snapshot = CalendarExpander.expand(
                new CalendarPayload("cal", List.of(master, override), "", FETCHED), DECEMBER);

        assertThat(snapshot.events()).extracting(CalendarEvent::title, e -> e.start().toInstant()).containsExactly(
                org.assertj.core.groups.Tuple.tuple("Serie", Instant.parse("2026-12-01T10:00:00Z")),
                org.assertj.core.groups.Tuple.tuple("Verschoben", Instant.parse("2026-12-02T15:00:00Z")),
                org.assertj.core.groups.Tuple.tuple("Serie", Instant.parse("2026-12-03T10:00:00Z")));
        // the override inherits the series' exact duration (none here: zero length)
        assertThat(snapshot.events().get(1).end()).isEqualTo(snapshot.events().get(1).start());
    }

    @Test
    void dateRecurrenceIdOverridesAnAllDayOccurrence() {
        CalendarSnapshot snapshot = expand(calendar(
                "BEGIN:VEVENT", "UID:w", "SUMMARY:Wäsche", "DTSTART;VALUE=DATE:20261201",
                "RRULE:FREQ=WEEKLY;COUNT=3", "END:VEVENT",
                "BEGIN:VEVENT", "UID:w", "RECURRENCE-ID;VALUE=DATE:20261208", "SUMMARY:Wäsche (Keller)",
                "DTSTART;VALUE=DATE:20261209", "END:VEVENT"));

        assertThat(snapshot.events()).extracting(CalendarEvent::startDate, CalendarEvent::title).containsExactly(
                org.assertj.core.groups.Tuple.tuple(LocalDate.of(2026, 12, 1), "Wäsche"),
                org.assertj.core.groups.Tuple.tuple(LocalDate.of(2026, 12, 9), "Wäsche (Keller)"),
                org.assertj.core.groups.Tuple.tuple(LocalDate.of(2026, 12, 15), "Wäsche"));
        assertThat(snapshot.events().get(1).recurrence())
                .isEqualTo(new RecurrenceInfo(RecurrenceInfo.Kind.OVERRIDE, "2026-12-08"));
        // all-day override without DTEND inherits the series' length of one day
        assertThat(snapshot.events().get(1).endDate()).isEqualTo(LocalDate.of(2026, 12, 10));
    }

    @Test
    void yearlyBirthdayFromLongAgoIsExpanded() {
        CalendarSnapshot snapshot = expand(calendar("BEGIN:VEVENT", "UID:b", "SUMMARY:Geburtstag",
                "DTSTART;VALUE=DATE:19501210", "DTEND;VALUE=DATE:19501211", "RRULE:FREQ=YEARLY", "END:VEVENT"));

        assertThat(snapshot.events()).singleElement().extracting(CalendarEvent::startDate)
                .isEqualTo(LocalDate.of(2026, 12, 10));
    }

    @Test
    void negativeOrBrokenDurationsFallBackToZeroLength() {
        CalendarSnapshot snapshot = expand(calendar(
                "BEGIN:VEVENT", "UID:n", "DTSTART:20261205T100000Z", "DURATION:-PT1H", "END:VEVENT",
                "BEGIN:VEVENT", "UID:x", "DTSTART:20261205T110000Z", "DURATION:soon", "END:VEVENT",
                "BEGIN:VEVENT", "UID:e", "DTSTART:20261205T120000Z", "DTEND:20261205T090000Z", "END:VEVENT"));

        assertThat(snapshot.events()).hasSize(3).allSatisfy(e -> assertThat(e.end()).isEqualTo(e.start()));
        assertThat(snapshot.problems()).extracting(FeedProblem::uid).containsExactly("x");
    }

    @Test
    void otherComponentsAreIgnored() {
        CalendarSnapshot snapshot = expand(calendar(
                "BEGIN:VTODO", "UID:t", "DTSTART:20261205T100000Z", "SUMMARY:Aufgabe", "END:VTODO",
                "BEGIN:VJOURNAL", "UID:j", "DTSTART:20261205T100000Z", "END:VJOURNAL"));

        assertThat(snapshot.events()).isEmpty();
        assertThat(snapshot.problems()).isEmpty();
    }

    @Test
    void untilRewritingFollowsTheSeriesValueType() {
        ResolvedZone berlin = ResolvedZone.of(BERLIN);

        assertThat(CalendarExpander.rewriteUntil("FREQ=WEEKLY;UNTIL=20261110T080000Z", false, berlin))
                .isEqualTo("FREQ=WEEKLY;UNTIL=20261110T090000");
        assertThat(CalendarExpander.rewriteUntil("FREQ=WEEKLY;UNTIL=20261110", false, berlin))
                .isEqualTo("FREQ=WEEKLY;UNTIL=20261110T235959");
        assertThat(CalendarExpander.rewriteUntil("FREQ=WEEKLY;UNTIL=20261231T225959Z", true, berlin))
                .isEqualTo("FREQ=WEEKLY;UNTIL=20261231");
        assertThat(CalendarExpander.rewriteUntil("FREQ=DAILY;COUNT=3;", false, berlin)).isEqualTo("FREQ=DAILY;COUNT=3");
    }

    @Test
    void multipleCalendarsInOneDocumentAreRead() {
        String ics = calendar("BEGIN:VEVENT", "UID:1", "DTSTART:20261205T100000Z", "END:VEVENT")
                + calendar("BEGIN:VEVENT", "UID:2", "DTSTART:20261206T100000Z", "END:VEVENT");

        assertThat(expand(ics).events()).extracting(CalendarEvent::uid).containsExactly("1", "2");
    }

    @Test
    void oneBrokenDocumentDoesNotAffectTheOthers() {
        CalendarPayload payload = new CalendarPayload("cal", List.of(
                new PayloadDocument("bad.ics", "", "<html>login</html>"),
                new PayloadDocument("good.ics", "", calendar("BEGIN:VEVENT", "UID:ok", "DTSTART:20261205T100000Z",
                        "END:VEVENT"))), "\"etag\"", FETCHED);

        CalendarSnapshot snapshot = CalendarExpander.expand(payload, DECEMBER);

        assertThat(snapshot.events()).extracting(CalendarEvent::uid).containsExactly("ok");
        assertThat(snapshot.problems()).singleElement().extracting(FeedProblem::source).isEqualTo("bad.ics");
        assertThat(snapshot.etag()).isEqualTo("\"etag\"");
    }

    @Test
    void truncatedDocumentYieldsProblemsInsteadOfAnException() {
        CalendarSnapshot snapshot = expand("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:cut\r\nDTSTART:2026120");

        assertThat(snapshot.events()).isEmpty();
        assertThat(snapshot.problems()).extracting(FeedProblem::uid).contains("cut");
    }

    @Test
    void eventsAreSortedByStartThenAllDayThenTitle() {
        CalendarSnapshot snapshot = expand(calendar(
                "BEGIN:VEVENT", "UID:3", "SUMMARY:b", "DTSTART;TZID=Europe/Berlin:20261205T000000", "END:VEVENT",
                "BEGIN:VEVENT", "UID:2", "SUMMARY:z", "DTSTART;VALUE=DATE:20261205", "END:VEVENT",
                "BEGIN:VEVENT", "UID:1", "SUMMARY:A", "DTSTART;TZID=Europe/Berlin:20261205T000000", "END:VEVENT"));

        assertThat(snapshot.events()).extracting(CalendarEvent::uid).containsExactly("2", "1", "3");
    }
}
