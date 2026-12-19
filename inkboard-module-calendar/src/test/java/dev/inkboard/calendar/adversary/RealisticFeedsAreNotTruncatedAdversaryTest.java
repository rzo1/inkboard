package dev.inkboard.calendar.adversary;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.ical.CalendarExpander;
import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Round 4: the recurrence budget must not cost anything on realistic feeds. One long-lived Google
 * plus Outlook style export (about 1,100 recurring series, most of them finished COUNT series from
 * 2008 on), 300 birthdays since 1950, a school timetable ({@code WEEKLY;COUNT=40}) with holiday
 * EXDATEs, German public holidays as single all-day events plus yearly rules. Everything in the
 * window must be expanded, with no problem entry at all.
 */
class RealisticFeedsAreNotTruncatedAdversaryTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** Covers Christmas and New Year, a DST-free period, and the school's last week before the break. */
    private static final ExpansionWindow WINDOW = ExpansionWindow.days(LocalDate.of(2026, 12, 14), 21, BERLIN);

    static String realisticFeed() {
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n"
                + "PRODID:-//Google Inc//Google Calendar 70.9054//EN\r\nCALSCALE:GREGORIAN\r\n"
                + "X-WR-TIMEZONE:Europe/Berlin\r\n");
        // Outlook ships its own VTIMEZONE with a Windows name
        ics.append("BEGIN:VTIMEZONE\r\nTZID:W. Europe Standard Time\r\n"
                + "BEGIN:STANDARD\r\nDTSTART:16010101T030000\r\nTZOFFSETFROM:+0200\r\nTZOFFSETTO:+0100\r\n"
                + "RRULE:FREQ=YEARLY;BYDAY=-1SU;BYMONTH=10\r\nEND:STANDARD\r\n"
                + "BEGIN:DAYLIGHT\r\nDTSTART:16010101T020000\r\nTZOFFSETFROM:+0100\r\nTZOFFSETTO:+0200\r\n"
                + "RRULE:FREQ=YEARLY;BYDAY=-1SU;BYMONTH=3\r\nEND:DAYLIGHT\r\nEND:VTIMEZONE\r\n");
        // 300 birthdays, yearly since 1950-1999, all-day; Google style (plain YEARLY) and Apple style (BYMONTH/BYMONTHDAY)
        for (int i = 0; i < 300; i++) {
            LocalDate birth = LocalDate.of(1950 + i % 50, 1 + i % 12, 1 + i % 28);
            String rule = i % 2 == 0 ? "FREQ=YEARLY"
                    : "FREQ=YEARLY;BYMONTH=" + birth.getMonthValue() + ";BYMONTHDAY=" + birth.getDayOfMonth();
            ics.append(event("birthday-" + i, "Geburtstag " + i, "DTSTART;VALUE=DATE:" + basic(birth),
                    "DTEND;VALUE=DATE:" + basic(birth.plusDays(1)), "RRULE:" + rule));
        }
        // 600 finished Google weekly series (WKST, COUNT, BYDAY) since 2008
        for (int i = 0; i < 600; i++) {
            LocalDate start = LocalDate.of(2008 + i % 17, 1 + i % 12, 1).with(java.time.DayOfWeek.TUESDAY);
            ics.append(event("google-" + i, "Jour fixe " + i, "DTSTART;TZID=Europe/Berlin:" + basic(start) + "T090000",
                    "DTEND;TZID=Europe/Berlin:" + basic(start) + "T100000",
                    "RRULE:FREQ=WEEKLY;WKST=MO;COUNT=10;BYDAY=TU,TH"));
        }
        // 300 finished Outlook series (INTERVAL=1, WKST=SU, Windows zone), 2010-2020
        for (int i = 0; i < 300; i++) {
            LocalDate start = LocalDate.of(2010 + i % 11, 1 + i % 12, 1).with(java.time.DayOfWeek.MONDAY);
            ics.append(event("outlook-" + i, "Abstimmung " + i,
                    "DTSTART;TZID=W. Europe Standard Time:" + basic(start) + "T140000",
                    "DTEND;TZID=W. Europe Standard Time:" + basic(start) + "T143000",
                    "RRULE:FREQ=WEEKLY;COUNT=20;INTERVAL=1;BYDAY=MO,WE,FR;WKST=SU"));
        }
        // still running: a daily stand-up since 2015 (UNTIL far ahead), monthly and yearly series with COUNT
        ics.append(event("standup", "Stand-up", "DTSTART;TZID=Europe/Berlin:20150105T091500",
                "DTEND;TZID=Europe/Berlin:20150105T093000",
                "RRULE:FREQ=WEEKLY;UNTIL=20301231T230000Z;INTERVAL=1;BYDAY=MO,TU,WE,TH,FR;WKST=SU"));
        ics.append(event("rent", "Miete", "DTSTART;VALUE=DATE:20120101", "DTEND;VALUE=DATE:20120102",
                "RRULE:FREQ=MONTHLY;BYMONTHDAY=1"));
        ics.append(event("bin", "Papiertonne", "DTSTART;VALUE=DATE:20100105", "DTEND;VALUE=DATE:20100106",
                "RRULE:FREQ=WEEKLY;INTERVAL=4;BYDAY=TU"));
        ics.append(event("club", "Vereinsabend", "DTSTART;TZID=Europe/Berlin:20100112T193000",
                "DTEND;TZID=Europe/Berlin:20100112T220000", "RRULE:FREQ=MONTHLY;COUNT=400;BYDAY=2TU"));
        ics.append(event("salary", "Gehalt", "DTSTART;VALUE=DATE:20050131", "DTEND;VALUE=DATE:20050201",
                "RRULE:FREQ=MONTHLY;COUNT=600;BYMONTHDAY=-1"));
        // school timetable: Mon-Fri lessons, COUNT=40 school weeks from 2026-09-14, Christmas break as EXDATEs
        String[] days = {"MO", "TU", "WE", "TH", "FR"};
        for (int d = 0; d < 5; d++) {
            for (int lesson = 0; lesson < 5; lesson++) {
                LocalDate first = LocalDate.of(2026, 9, 14).plusDays(d);
                String time = String.format("%02d0000", 8 + lesson);
                ics.append(event("school-" + d + "-" + lesson, "Stunde " + (lesson + 1),
                        "DTSTART;TZID=Europe/Berlin:" + basic(first) + "T" + time,
                        "DURATION:PT45M", "RRULE:FREQ=WEEKLY;COUNT=40;BYDAY=" + days[d],
                        "EXDATE;TZID=Europe/Berlin:" + basic(LocalDate.of(2026, 12, 21).plusDays(d)) + "T" + time
                                + "," + basic(LocalDate.of(2026, 12, 28).plusDays(d)) + "T" + time));
            }
        }
        // German holidays: Google's holiday calendar ships single all-day events per year
        for (int year = 2016; year <= 2030; year++) {
            for (String[] h : new String[][] {{"0101", "Neujahr"}, {"0106", "Heilige Drei Koenige"},
                    {"0501", "Tag der Arbeit"}, {"1003", "Tag der Deutschen Einheit"}, {"1101", "Allerheiligen"},
                    {"1224", "Heiligabend"}, {"1225", "1. Weihnachtstag"}, {"1226", "2. Weihnachtstag"},
                    {"1231", "Silvester"}}) {
                LocalDate day = LocalDate.parse(year + "-" + h[0].substring(0, 2) + "-" + h[0].substring(2));
                ics.append(event("holiday-" + year + h[0], h[1], "DTSTART;VALUE=DATE:" + basic(day),
                        "DTEND;VALUE=DATE:" + basic(day.plusDays(1))));
            }
        }
        // and a yearly-rule holiday calendar (Thunderbird style)
        ics.append(event("xmas-rule", "Weihnachten (Regel)", "DTSTART;VALUE=DATE:19900101",
                "DTEND;VALUE=DATE:19900102", "RRULE:FREQ=YEARLY;BYMONTH=12;BYMONTHDAY=25,26"));
        return ics.append("END:VCALENDAR\r\n").toString();
    }

    private static String event(String uid, String summary, String... properties) {
        StringBuilder e = new StringBuilder("BEGIN:VEVENT\r\nUID:").append(uid).append("\r\nSUMMARY:").append(summary)
                .append("\r\nDTSTAMP:20261201T120000Z\r\n");
        for (String p : properties) {
            e.append(p).append("\r\n");
        }
        return e.append("END:VEVENT\r\n").toString();
    }

    private static String basic(LocalDate date) {
        return date.toString().replace("-", "");
    }

    private static long count(List<CalendarEvent> events, String uidPrefix) {
        return events.stream().filter(e -> e.uid().startsWith(uidPrefix)).count();
    }

    @Test
    void longLivedMixedExportIsExpandedCompletelyWithoutProblems() {
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", realisticFeed(), WINDOW,
                Instant.parse("2026-12-14T00:00:00Z"));
        List<CalendarEvent> events = snapshot.events();

        assertThat(snapshot.problems()).as("a realistic feed must produce no problem entry").isEmpty();
        // birthdays: 300 birthdays spread over months 1..12 and days 1..28; December has 25 (i % 12 == 11)
        // whose day of month (1 + i % 28) is 14..31 -> count them exactly
        long decemberBirthdays = java.util.stream.IntStream.range(0, 300)
                .filter(i -> i % 12 == 11 && 1 + i % 28 >= 14).count();
        long januaryBirthdays = java.util.stream.IntStream.range(0, 300)
                .filter(i -> i % 12 == 0 && 1 + i % 28 <= 3).count();
        assertThat(count(events, "birthday-")).isEqualTo(decemberBirthdays + januaryBirthdays);
        // finished series contribute nothing
        assertThat(count(events, "google-")).isZero();
        assertThat(count(events, "outlook-")).isZero();
        // stand-up: weekdays 2026-12-14 .. 2027-01-03 = 15
        assertThat(count(events, "standup")).isEqualTo(15);
        assertThat(events.stream().filter(e -> e.uid().equals("standup"))
                .allMatch(e -> e.start().withZoneSameInstant(BERLIN).toLocalTime().equals(LocalTime.of(9, 15))))
                .isTrue();
        assertThat(count(events, "rent")).isEqualTo(1); // 2027-01-01
        assertThat(count(events, "club")).isEqualTo(0); // 2nd Tuesday: 2026-12-08 and 2027-01-12, both outside
        assertThat(count(events, "salary")).isEqualTo(1); // 2026-12-31 (COUNT 600 from 2005 runs to 2054)
        // school: week of 2026-12-14 only (21 and 28 excluded), 25 lessons
        assertThat(count(events, "school-")).isEqualTo(25);
        // holidays in window: 24, 25, 26, 31 Dec 2026 and 1 Jan 2027 (single events) + 25, 26 Dec (rule)
        assertThat(count(events, "holiday-")).isEqualTo(5);
        assertThat(count(events, "xmas-rule")).isEqualTo(2);
    }

    /**
     * The payload budget charges a COUNT series for every period from DTSTART to the window end,
     * although ical4j stops after COUNT candidates. A long-lived export with many finished COUNT
     * series (here 2,000 Google style {@code WEEKLY;COUNT=10;BYDAY=TU,TH} series from 2010; real
     * ical4j work about 20 candidates each) uses up the 2,000,000 budget, and the running series
     * behind them are skipped ("Feed too large").
     */
    @Test
    void finishedCountSeriesAreChargedUpToTheWindowAndCrowdOutRunningOnes() {
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n");
        for (int i = 0; i < 2_000; i++) {
            LocalDate start = LocalDate.of(2010 + i % 5, 1 + i % 12, 1).with(java.time.DayOfWeek.TUESDAY);
            ics.append(event("google-" + i, "Jour fixe " + i, "DTSTART;TZID=Europe/Berlin:" + basic(start) + "T090000",
                    "RRULE:FREQ=WEEKLY;WKST=MO;COUNT=10;BYDAY=TU,TH"));
        }
        ics.append(event("standup", "Stand-up", "DTSTART;TZID=Europe/Berlin:20150105T091500",
                "RRULE:FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"));
        ics.append("END:VCALENDAR\r\n");
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics.toString(), WINDOW,
                Instant.parse("2026-12-14T00:00:00Z"));
        assertThat(snapshot.problems()).as("finished COUNT series cost ical4j almost nothing").isEmpty();
        assertThat(count(snapshot.events(), "standup")).isEqualTo(15);
    }
}
