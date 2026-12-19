package dev.inkboard.calendar.ical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.FeedProblem;
import dev.inkboard.calendar.model.RecurrenceInfo;
import dev.inkboard.calendar.testsupport.Fixtures;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The M2 acceptance fixtures through the full parse + expansion path. */
class CalendarExpanderFixtureTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Instant FETCHED = Instant.parse("2026-12-06T10:00:00Z");

    private static CalendarSnapshot expand(String fixture, LocalDate first, LocalDate endExclusive, ZoneId zone) {
        return CalendarExpander.expand("cal-1", Fixtures.text("ics/" + fixture),
                new ExpansionWindow(first, endExclusive, zone), FETCHED);
    }

    private static CalendarSnapshot expand(String fixture, LocalDate first, LocalDate endExclusive) {
        return expand(fixture, first, endExclusive, BERLIN);
    }

    private static List<CalendarEvent> withUid(CalendarSnapshot snapshot, String uid) {
        return snapshot.events().stream().filter(e -> e.uid().equals(uid)).toList();
    }

    // --- weekly RRULE with EXDATE across the DST changes (Europe/Berlin) -------------------------

    @Test
    void weeklySeriesKeepsItsWallTimeAcrossTheOctoberDstChangeAndHonoursExdates() {
        CalendarSnapshot snapshot = expand("weekly-dst-exdate.ics", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 1));

        List<CalendarEvent> chor = withUid(snapshot, "chor-probe-2026@example.org");

        // Oct 29 excluded by a TZID EXDATE, Nov 12 by a UTC EXDATE (17:00Z = 18:00 CET)
        assertThat(chor).extracting(e -> e.start().toLocalDate()).containsExactly(
                LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 8), LocalDate.of(2026, 10, 15),
                LocalDate.of(2026, 10, 22), LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 19),
                LocalDate.of(2026, 11, 26));
        assertThat(chor).allSatisfy(e -> {
            assertThat(e.start().toLocalTime()).isEqualTo(LocalTime.of(18, 0));
            assertThat(e.end().toLocalTime()).isEqualTo(LocalTime.of(19, 30));
            assertThat(e.allDay()).isFalse();
            assertThat(e.title()).isEqualTo("Chorprobe");
            assertThat(e.location()).isEqualTo("Gemeindehaus");
            assertThat(e.recurrence().kind()).isEqualTo(RecurrenceInfo.Kind.OCCURRENCE);
        });
        CalendarEvent beforeChange = chor.get(3);
        CalendarEvent afterChange = chor.get(4);
        assertThat(beforeChange.start().toInstant()).isEqualTo(Instant.parse("2026-10-22T16:00:00Z"));
        assertThat(afterChange.start().toInstant()).isEqualTo(Instant.parse("2026-11-05T17:00:00Z"));
        assertThat(afterChange.recurrence().recurrenceId()).isEqualTo("2026-11-05T17:00:00Z");
        assertThat(snapshot.problems()).isEmpty();
    }

    @Test
    void weeklySeriesAcrossTheMarchDstChangeEndsInclusivelyAtUntil() {
        CalendarSnapshot snapshot = expand("weekly-dst-exdate.ics", LocalDate.of(2027, 3, 15), LocalDate.of(2027, 5, 1));

        assertThat(withUid(snapshot, "chor-probe-2026@example.org"))
                .extracting(e -> e.start().toInstant())
                .containsExactly(
                        Instant.parse("2027-03-18T17:00:00Z"),   // CET
                        Instant.parse("2027-04-01T16:00:00Z"),   // CEST; Mar 25 and Apr 8 excluded
                        Instant.parse("2027-04-15T16:00:00Z"));  // == UNTIL, inclusive
    }

    @Test
    void occurrencesInTheDstGapMoveForwardAndInTheOverlapTakeTheEarlierOffset() {
        CalendarSnapshot autumn = expand("weekly-dst-exdate.ics", LocalDate.of(2026, 10, 18), LocalDate.of(2026, 11, 2));
        List<CalendarEvent> autumnShifts = withUid(autumn, "nachtschicht@example.org");

        assertThat(autumnShifts).extracting(e -> e.start().toInstant(), e -> e.end().toInstant()).containsExactly(
                tuple(Instant.parse("2026-10-18T00:30:00Z"), Instant.parse("2026-10-18T01:30:00Z")),
                // 02:30 exists twice on Oct 25: the first one (CEST) is used, DURATION PT1H is exact
                tuple(Instant.parse("2026-10-25T00:30:00Z"), Instant.parse("2026-10-25T01:30:00Z")),
                tuple(Instant.parse("2026-11-01T01:30:00Z"), Instant.parse("2026-11-01T02:30:00Z")));
        assertThat(autumnShifts.get(0).title()).isEqualTo("Nachtschicht Übergabe");

        CalendarSnapshot spring = expand("weekly-dst-exdate.ics", LocalDate.of(2027, 3, 21), LocalDate.of(2027, 3, 29));
        // 02:30 does not exist on Mar 28, 2027: it becomes 03:30 CEST
        assertThat(withUid(spring, "nachtschicht@example.org")).extracting(CalendarEvent::start).containsExactly(
                ZonedDateTime.of(2027, 3, 21, 2, 30, 0, 0, BERLIN),
                ZonedDateTime.of(2027, 3, 28, 3, 30, 0, 0, BERLIN));
    }

    @Test
    void countLimitsTheSeries() {
        CalendarSnapshot snapshot = expand("weekly-dst-exdate.ics", LocalDate.of(2027, 4, 1), LocalDate.of(2027, 6, 1));

        // COUNT=26 from Oct 18, 2026: the last occurrence is Apr 11, 2027
        assertThat(withUid(snapshot, "nachtschicht@example.org")).extracting(e -> e.start().toLocalDate())
                .containsExactly(LocalDate.of(2027, 4, 4), LocalDate.of(2027, 4, 11));
    }

    // --- all-day ------------------------------------------------------------------------------

    @Test
    void allDayAndMultiDayAllDayEventsUseExclusiveEndDates() {
        CalendarSnapshot snapshot = expand("all-day.ics", LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 10));

        CalendarEvent christmasEve = withUid(snapshot, "brueckentag@example.org").getFirst();
        assertThat(christmasEve.allDay()).isTrue();
        assertThat(christmasEve.start()).isEqualTo(ZonedDateTime.of(2026, 12, 24, 0, 0, 0, 0, BERLIN));
        assertThat(christmasEve.endDate()).isEqualTo(LocalDate.of(2026, 12, 25));
        assertThat(christmasEve.lastDay(BERLIN)).isEqualTo(LocalDate.of(2026, 12, 24));
        assertThat(christmasEve.recurrence()).isEqualTo(RecurrenceInfo.SINGLE);

        CalendarEvent skiing = withUid(snapshot, "skiurlaub@example.org").getFirst();
        assertThat(skiing.startDate()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(skiing.endDate()).isEqualTo(LocalDate.of(2027, 1, 2));
        assertThat(skiing.lastDay(BERLIN)).isEqualTo(LocalDate.of(2027, 1, 1));
        assertThat(skiing.occursOn(LocalDate.of(2027, 1, 1), BERLIN)).isTrue();
        assertThat(skiing.occursOn(LocalDate.of(2027, 1, 2), BERLIN)).isFalse();

        CalendarEvent noEnd = withUid(snapshot, "stefanitag@example.org").getFirst();
        assertThat(noEnd.endDate()).isEqualTo(LocalDate.of(2026, 12, 27));

        CalendarEvent withDuration = withUid(snapshot, "wochenende@example.org").getFirst();
        assertThat(withDuration.startDate()).isEqualTo(LocalDate.of(2026, 12, 19));
        assertThat(withDuration.endDate()).isEqualTo(LocalDate.of(2026, 12, 21));
        assertThat(withDuration.title()).isEqualTo("Besuch bei Tante Käthe");
    }

    @Test
    void recurringAllDaySeriesWithUtcUntilAndDateExdate() {
        CalendarSnapshot snapshot = expand("all-day.ics", LocalDate.of(2026, 12, 1), LocalDate.of(2027, 2, 1));

        List<CalendarEvent> bins = withUid(snapshot, "muell@example.org");
        assertThat(bins).extracting(CalendarEvent::startDate)
                .containsExactly(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 16));
        assertThat(bins).allSatisfy(e -> assertThat(e.allDay()).isTrue());
        assertThat(bins.getFirst().recurrence()).isEqualTo(
                new RecurrenceInfo(RecurrenceInfo.Kind.OCCURRENCE, "2026-12-02"));
    }

    @Test
    void multiDayAllDayEventOverlappingTheWindowStartIsIncluded() {
        assertThat(withUid(expand("all-day.ics", LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 5)),
                "skiurlaub@example.org")).hasSize(1);
        assertThat(withUid(expand("all-day.ics", LocalDate.of(2027, 1, 2), LocalDate.of(2027, 1, 5)),
                "skiurlaub@example.org")).isEmpty();
        assertThat(withUid(expand("all-day.ics", LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 28)),
                "skiurlaub@example.org")).isEmpty();
    }

    // --- overridden instances -------------------------------------------------------------------

    @Test
    void overriddenAndCancelledInstancesReplaceTheirOccurrences() {
        CalendarSnapshot snapshot = expand("override.ics", LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 15));

        List<CalendarEvent> jogging = withUid(snapshot, "joggen-series@example.org");
        assertThat(jogging).extracting(CalendarEvent::start, CalendarEvent::title, e -> e.recurrence().kind())
                .containsExactly(
                        tuple(ZonedDateTime.of(2026, 12, 1, 7, 30, 0, 0, BERLIN), "Joggen", RecurrenceInfo.Kind.OCCURRENCE),
                        tuple(ZonedDateTime.of(2026, 12, 8, 19, 0, 0, 0, BERLIN), "Joggen (abends)",
                                RecurrenceInfo.Kind.OVERRIDE),
                        // Dec 15 is cancelled
                        tuple(ZonedDateTime.of(2026, 12, 22, 7, 30, 0, 0, BERLIN), "Joggen", RecurrenceInfo.Kind.OCCURRENCE),
                        // Dec 29 was moved to Dec 27; the override has no SUMMARY and inherits the series title
                        tuple(ZonedDateTime.of(2026, 12, 27, 10, 0, 0, 0, BERLIN), "Joggen", RecurrenceInfo.Kind.OVERRIDE),
                        tuple(ZonedDateTime.of(2027, 1, 5, 7, 30, 0, 0, BERLIN), "Joggen", RecurrenceInfo.Kind.OCCURRENCE));

        CalendarEvent moved = jogging.get(3);
        assertThat(moved.recurrence().recurrenceId()).isEqualTo("2026-12-29T06:30:00Z");
        assertThat(moved.end()).isEqualTo(ZonedDateTime.of(2026, 12, 27, 11, 0, 0, 0, BERLIN));
        assertThat(jogging.get(1).recurrence().recurrenceId()).isEqualTo("2026-12-08T06:30:00Z");
        assertThat(jogging.get(1).occurrenceKey()).isEqualTo("joggen-series@example.org/2026-12-08T06:30:00Z");
    }

    @Test
    void anOverrideMovedOutOfTheWindowLeavesNoTrace() {
        CalendarSnapshot snapshot = expand("override.ics", LocalDate.of(2026, 12, 29), LocalDate.of(2026, 12, 30));

        assertThat(withUid(snapshot, "joggen-series@example.org")).isEmpty();
    }

    @Test
    void anOverrideWithoutItsSeriesIsShownOnItsOwn() {
        CalendarSnapshot snapshot = expand("override.ics", LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 15));

        assertThat(withUid(snapshot, "orphan-instance@example.org")).singleElement().satisfies(e -> {
            assertThat(e.start().toInstant()).isEqualTo(Instant.parse("2026-12-10T11:00:00Z"));
            assertThat(e.recurrence().kind()).isEqualTo(RecurrenceInfo.Kind.OVERRIDE);
        });
    }

    // --- cancelled ------------------------------------------------------------------------------

    @Test
    void cancelledEventsAndSeriesAreExcluded() {
        CalendarSnapshot snapshot = expand("cancelled.ics", LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1));

        assertThat(snapshot.events()).extracting(CalendarEvent::title).containsExactly("Elternabend");
    }

    // --- time zones -----------------------------------------------------------------------------

    @Test
    void timeZonesFromIanaWindowsVtimezoneAndVendorPrefixesAreResolved() {
        CalendarSnapshot snapshot = expand("timezones-lf.ics", LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 14));

        assertThat(snapshot.events()).extracting(CalendarEvent::uid, e -> e.start().toInstant()).containsExactly(
                tuple("outlook-windows-name", Instant.parse("2026-12-07T08:00:00Z")),
                tuple("outlook-custom-zone", Instant.parse("2026-12-08T08:00:00Z")),
                tuple("fixed-offset-zone", Instant.parse("2026-12-08T14:00:00Z")),
                tuple("mozilla-prefix", Instant.parse("2026-12-09T14:00:00Z")),
                tuple("floating", Instant.parse("2026-12-10T08:00:00Z")),
                tuple("utc", Instant.parse("2026-12-11T09:00:00Z")),
                tuple("unknown-zone", Instant.parse("2026-12-12T08:00:00Z")),
                tuple("windows-name-without-vtimezone", Instant.parse("2026-12-13T08:00:00Z")));
        assertThat(snapshot.events()).allSatisfy(e -> assertThat(e.start().getZone()).isEqualTo(BERLIN));
        assertThat(snapshot.problems()).singleElement().extracting(FeedProblem::message).asString()
                .contains("Mars/Olympus_Mons");
    }

    @Test
    void floatingTimesFollowTheExpansionZone() {
        ZoneId newYork = ZoneId.of("America/New_York");
        CalendarSnapshot snapshot = expand("timezones-lf.ics", LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 14),
                newYork);

        CalendarEvent floating = withUid(snapshot, "floating").getFirst();
        assertThat(floating.start()).isEqualTo(ZonedDateTime.of(2026, 12, 10, 9, 0, 0, 0, newYork));
        CalendarEvent utc = withUid(snapshot, "utc").getFirst();
        assertThat(utc.start()).isEqualTo(ZonedDateTime.of(2026, 12, 11, 4, 0, 0, 0, newYork));
    }

    // --- umlauts, long titles, folding ----------------------------------------------------------

    @Test
    void umlautsEscapesAndFoldedLinesAreDecoded() {
        CalendarSnapshot snapshot = expand("umlauts-long-title.ics", LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 21));

        CalendarEvent umlauts = withUid(snapshot, "umlaute@example.org").getFirst();
        assertThat(umlauts.title()).isEqualTo("Größe messen & Müßiggang genießen – Ärger über Öl? Übung!");
        assertThat(umlauts.location()).isEqualTo("Straße der Einheit 1, Fürth; Hinterhof");

        CalendarEvent medium = withUid(snapshot, "mittel-lang@example.org").getFirst();
        assertThat(medium.title()).isEqualTo(Fixtures.text("ics/medium-title.txt"));
        assertThat(medium.location()).isEqualTo("Gemeindehalle Eingang Süd");
    }

    @Test
    void overlongTitlesAreCutAtTheLimitWithAnEllipsis() {
        CalendarSnapshot snapshot = expand("umlauts-long-title.ics", LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 21));
        String full = Fixtures.text("ics/long-title.txt");
        assertThat(full.codePointCount(0, full.length())).isGreaterThan(CalendarExpander.MAX_TEXT_LENGTH);

        String title = withUid(snapshot, "sehr-lang@example.org").getFirst().title();

        assertThat(title.codePointCount(0, title.length())).isLessThanOrEqualTo(CalendarExpander.MAX_TEXT_LENGTH);
        assertThat(title).endsWith("…");
        assertThat(full).startsWith(title.substring(0, title.length() - 1));
        assertThat(title).startsWith("Jahreshauptversammlung des Fördervereins der Grundschule am Märchenwald");
    }

    // --- malformed input ------------------------------------------------------------------------

    @Test
    void malformedFeedKeepsTheGoodEventsAndReportsTheBrokenOnes() {
        CalendarSnapshot snapshot = expand("malformed.ics", LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1));

        assertThat(snapshot.events()).extracting(CalendarEvent::uid).containsExactly("good-1", "bad-end", "good-2");
        CalendarEvent badEnd = withUid(snapshot, "bad-end").getFirst();
        assertThat(badEnd.end()).isEqualTo(badEnd.start());

        assertThat(snapshot.problems()).extracting(FeedProblem::uid)
                .contains("bad-date", "bad-rrule", "no-start", "bad-end", "unterminated");
        assertThat(snapshot.problems()).extracting(FeedProblem::message)
                .anySatisfy(m -> assertThat(m).startsWith("Malformed iCalendar document"));
        assertThat(snapshot.problems()).filteredOn(p -> p.uid().equals("bad-date"))
                .extracting(FeedProblem::message).singleElement().asString().contains("Invalid date/time in DTSTART");
        assertThat(snapshot.problems()).filteredOn(p -> p.uid().equals("bad-rrule"))
                .extracting(FeedProblem::message).singleElement().asString().contains("invalid RRULE");
        assertThat(snapshot.problems()).filteredOn(p -> p.uid().equals("no-start"))
                .extracting(FeedProblem::message).singleElement().asString().contains("missing DTSTART");
        assertThat(snapshot.problems()).filteredOn(p -> p.uid().equals("unterminated"))
                .extracting(FeedProblem::message).singleElement().asString().contains("missing END:VEVENT");
    }

    @Test
    void htmlInsteadOfICalendarIsAProblemNotACrash() {
        CalendarSnapshot snapshot = expand("../ics/not-ical.html", LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1));

        assertThat(snapshot.events()).isEmpty();
        assertThat(snapshot.problems()).singleElement().extracting(FeedProblem::message).asString()
                .startsWith("Not an iCalendar document").contains("<!DOCTYPE html>");
    }

    @Test
    void fetchMetadataIsCarriedIntoTheSnapshot() {
        CalendarSnapshot snapshot = expand("all-day.ics", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2));

        assertThat(snapshot.calendarId()).isEqualTo("cal-1");
        assertThat(snapshot.fetchedAt()).isEqualTo(FETCHED);
        assertThat(snapshot.window()).isEqualTo(new ExpansionWindow(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2), BERLIN));
        assertThat(snapshot.events()).allSatisfy(e -> assertThat(e.calendarId()).isEqualTo("cal-1"));
    }
}
