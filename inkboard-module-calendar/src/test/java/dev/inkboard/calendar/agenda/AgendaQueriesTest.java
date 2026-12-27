package dev.inkboard.calendar.agenda;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.RecurrenceInfo;
import dev.inkboard.calendar.testsupport.Fixtures;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class AgendaQueriesTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** Wednesday, Dec 9, 2026, 12:00 in Berlin. */
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 12, 9, 12, 0, 0, 0, BERLIN);

    private static CalendarEvent timed(String uid, String title, String start, String end) {
        return new CalendarEvent("cal", uid, title, "", ZonedDateTime.of(java.time.LocalDateTime.parse(start), BERLIN),
                ZonedDateTime.of(java.time.LocalDateTime.parse(end), BERLIN), false, RecurrenceInfo.SINGLE);
    }

    private static CalendarEvent allDay(String uid, String title, String first, String endExclusive) {
        return new CalendarEvent("cal", uid, title, "", LocalDate.parse(first).atStartOfDay(BERLIN),
                LocalDate.parse(endExclusive).atStartOfDay(BERLIN), true, RecurrenceInfo.SINGLE);
    }

    private static List<String> titles(AgendaDay day) {
        return day.entries().stream().map(e -> e.event().title()).toList();
    }

    private final List<CalendarEvent> events = List.of(
            timed("past", "Frühstück", "2026-12-09T08:00", "2026-12-09T09:00"),
            timed("now", "Mittagessen", "2026-12-09T11:30", "2026-12-09T12:30"),
            timed("later", "Zahnarzt", "2026-12-09T16:00", "2026-12-09T17:00"),
            timed("later-b", "abendessen", "2026-12-09T16:00", "2026-12-09T17:00"),
            allDay("allday", "Müllabfuhr", "2026-12-09", "2026-12-10"),
            allDay("multi", "Skiurlaub", "2026-12-08", "2026-12-12"),
            timed("night", "Nachtzug", "2026-12-10T22:00", "2026-12-11T06:00"),
            timed("next-week", "Elternabend", "2026-12-15T19:00", "2026-12-15T21:00"),
            timed("last-week", "Weihnachtsmarkt", "2026-12-06T17:00", "2026-12-06T20:00"));

    @Test
    void todaySortsAllDayFirstThenByStartThenTitleAndHidesEndedEvents() {
        AgendaDay today = AgendaQueries.today(events, NOW, AgendaOptions.DEFAULT);

        assertThat(today.date()).isEqualTo(LocalDate.of(2026, 12, 9));
        // all-day: Skiurlaub started earlier, so it comes first; then start; same start -> title (case-insensitive)
        assertThat(titles(today)).containsExactly("Skiurlaub", "Müllabfuhr", "Mittagessen", "abendessen", "Zahnarzt");
        assertThat(today.hiddenCount()).isZero();
        assertThat(today.entries().getFirst()).satisfies(e -> {
            assertThat(e.continuesFromBefore()).isTrue();
            assertThat(e.continuesAfter()).isTrue();
        });
    }

    @Test
    void endedEventsCanBeShown() {
        AgendaDay today = AgendaQueries.today(events, NOW, new AgendaOptions(0, true, false));

        assertThat(titles(today)).contains("Frühstück");
    }

    @Test
    void allDayEventsCanBeHidden() {
        AgendaDay today = AgendaQueries.today(events, NOW, new AgendaOptions(0, false, true));

        assertThat(titles(today)).containsExactly("Mittagessen", "abendessen", "Zahnarzt");
    }

    @Test
    void maxItemsPerDayIsCounted() {
        AgendaDay today = AgendaQueries.today(events, NOW, new AgendaOptions(2, true, true));

        assertThat(titles(today)).containsExactly("Skiurlaub", "Müllabfuhr");
        assertThat(today.hiddenCount()).isEqualTo(3);
    }

    @Test
    void upcomingGroupsByLocalDateAndSpreadsMultiDayEvents() {
        AgendaView view = AgendaQueries.upcoming(events, NOW, 7, AgendaOptions.DEFAULT);

        assertThat(view.days()).extracting(AgendaDay::date).containsExactly(
                LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 11),
                LocalDate.of(2026, 12, 15));
        assertThat(titles(view.days().get(1))).containsExactly("Skiurlaub", "Nachtzug");
        assertThat(titles(view.days().get(2))).containsExactly("Skiurlaub", "Nachtzug");
        AgendaEntry nightContinued = view.days().get(2).entries().get(1);
        assertThat(nightContinued.continuesFromBefore()).isTrue();
        assertThat(nightContinued.continuesAfter()).isFalse();
        assertThat(view.hiddenCount()).isZero();
    }

    @Test
    void upcomingMaxItemsIsATotalAcrossDays() {
        AgendaView view = AgendaQueries.upcoming(events, NOW, 7, new AgendaOptions(6, true, true));

        assertThat(view.days()).extracting(AgendaDay::date, d -> d.entries().size(), AgendaDay::hiddenCount)
                .containsExactly(
                        tuple(LocalDate.of(2026, 12, 9), 5, 0),
                        tuple(LocalDate.of(2026, 12, 10), 1, 1));
        // Dec 10: 1 hidden, Dec 11: 2, Dec 15: 1
        assertThat(view.hiddenCount()).isEqualTo(4);
    }

    @Test
    void upcomingStartsAtNowsDateAndCoversExactlyNDays() {
        AgendaView twoDays = AgendaQueries.upcoming(events, NOW, 2, AgendaOptions.DEFAULT);

        assertThat(twoDays.days()).extracting(AgendaDay::date)
                .containsExactly(LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 10));
        assertThatThrownBy(() -> AgendaQueries.upcoming(events, NOW, 0, AgendaOptions.DEFAULT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void weekIsMondayToSundayWithEmptyDays() {
        List<AgendaDay> week = AgendaQueries.week(events, NOW, new AgendaOptions(0, true, false));

        assertThat(week).hasSize(7);
        assertThat(week.getFirst().date()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(week.getFirst().date().getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(week.getLast().date()).isEqualTo(LocalDate.of(2026, 12, 13));
        assertThat(week.getFirst().isEmpty()).isTrue();
        assertThat(titles(week.get(1))).containsExactly("Skiurlaub");
        assertThat(titles(week.get(2))).containsExactly("Skiurlaub", "Müllabfuhr", "Frühstück", "Mittagessen",
                "abendessen", "Zahnarzt");
        assertThat(week.get(5).isEmpty()).isTrue();
    }

    @Test
    void weekForADateIgnoresHideEndedAndLimitsPerDay() {
        List<AgendaDay> week = AgendaQueries.week(events, LocalDate.of(2026, 12, 13), BERLIN, new AgendaOptions(1, true, true));

        assertThat(week.get(2).entries()).hasSize(1);
        assertThat(week.get(2).hiddenCount()).isEqualTo(5);
        assertThat(week.get(0).date()).isEqualTo(LocalDate.of(2026, 12, 7));
    }

    @Test
    void nextSevenDaysStartTodayAndHideWhatHasEnded() {
        List<AgendaDay> days = AgendaQueries.nextSevenDays(events, NOW, new AgendaOptions(0, true, true));

        assertThat(days).extracting(AgendaDay::date).containsExactly(LocalDate.of(2026, 12, 9),
                LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 11), LocalDate.of(2026, 12, 12),
                LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 15));
        assertThat(titles(days.getFirst())).containsExactly("Skiurlaub", "Müllabfuhr", "Mittagessen", "abendessen",
                "Zahnarzt");
    }

    @Test
    void displayZoneDecidesTheDayOfTimedEventsButNotOfAllDayEvents() {
        ZoneId newYork = ZoneId.of("America/New_York");
        ZonedDateTime nowInNewYork = ZonedDateTime.of(2026, 12, 10, 12, 0, 0, 0, newYork);

        AgendaView view = AgendaQueries.upcoming(events, nowInNewYork, 1, AgendaOptions.DEFAULT);

        // Nachtzug 22:00 Berlin = 16:00 New York on Dec 10, ends 00:00 New York on Dec 11 (exclusive)
        AgendaDay day = view.days().getFirst();
        assertThat(titles(day)).containsExactly("Skiurlaub", "Nachtzug");
        assertThat(day.entries().get(1).start()).isEqualTo(ZonedDateTime.of(2026, 12, 10, 16, 0, 0, 0, newYork));
        assertThat(day.entries().get(1).continuesAfter()).isFalse();
    }

    @Test
    void orderIsStableForEqualEventsFromDifferentCalendars() {
        CalendarEvent a = new CalendarEvent("a", "uid", "Termin", "", NOW, NOW.plusHours(1), false, RecurrenceInfo.SINGLE);
        CalendarEvent b = new CalendarEvent("b", "uid", "Termin", "", NOW, NOW.plusHours(1), false, RecurrenceInfo.SINGLE);
        List<CalendarEvent> shuffled = new ArrayList<>(List.of(b, a));
        Collections.reverse(shuffled);

        assertThat(AgendaQueries.today(List.of(b, a), NOW, AgendaOptions.DEFAULT).entries())
                .extracting(e -> e.event().calendarId()).containsExactly("a", "b");
        assertThat(AgendaQueries.today(shuffled, NOW, AgendaOptions.DEFAULT).entries())
                .extracting(e -> e.event().calendarId()).containsExactly("a", "b");
    }

    @Test
    void zeroLengthEventAtNowIsStillShown() {
        CalendarEvent reminder = new CalendarEvent("cal", "r", "Erinnerung", "", NOW, NOW, false, RecurrenceInfo.SINGLE);

        assertThat(AgendaQueries.today(List.of(reminder), NOW, AgendaOptions.DEFAULT).entries()).hasSize(1);
        assertThat(AgendaQueries.today(List.of(reminder), NOW.plusMinutes(1), AgendaOptions.DEFAULT).entries()).isEmpty();
    }

    @Test
    void worksOnExpandedFixtureEventsAcrossTheDstChange() {
        List<CalendarEvent> expanded = CalendarExpander.expand("chor", Fixtures.text("ics/weekly-dst-exdate.ics"),
                new ExpansionWindow(LocalDate.of(2026, 10, 19), LocalDate.of(2026, 11, 9), BERLIN),
                Instant.parse("2026-10-19T00:00:00Z")).events();

        List<AgendaDay> weekOfChange = AgendaQueries.week(expanded, LocalDate.of(2026, 10, 25), BERLIN,
                new AgendaOptions(0, true, false));

        assertThat(weekOfChange.get(3).entries()).extracting(e -> e.start().toLocalTime().toString())
                .containsExactly("18:00");
        assertThat(weekOfChange.get(6).entries()).extracting(e -> e.event().title(), e -> e.start().toLocalTime().toString())
                .containsExactly(tuple("Nachtschicht Übergabe", "02:30"));
    }
}
