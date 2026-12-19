package dev.inkboard.calendar.ical;

import static org.assertj.core.api.Assertions.assertThat;

import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.FeedProblem;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Boundary tests of the hard structural limits applied before ical4j sees any input. */
class StructuralLimitsTest {

    private static final ExpansionWindow WINDOW =
            ExpansionWindow.days(LocalDate.of(2026, 12, 1), 14, ZoneId.of("Europe/Berlin"));
    private static final Instant FETCHED = Instant.parse("2026-12-01T00:00:00Z");

    private static String calendar(String body) {
        return "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n" + body + "END:VCALENDAR\r\n";
    }

    private static String event(String uid, String... lines) {
        StringBuilder s = new StringBuilder("BEGIN:VEVENT\r\nUID:" + uid + "\r\nSUMMARY:" + uid + "\r\n");
        for (String line : lines) {
            s.append(line).append("\r\n");
        }
        return s.append("END:VEVENT\r\n").toString();
    }

    private static List<String> uids(CalendarSnapshot snapshot) {
        return snapshot.events().stream().map(CalendarEvent::uid).toList();
    }

    private static List<String> messages(CalendarSnapshot snapshot) {
        return snapshot.problems().stream().map(FeedProblem::message).toList();
    }

    // --- reader: properties per component, lines per document ------------------------------------

    @Test
    void exactlyTheMaximumNumberOfPropertiesIsKeptOneMoreIsDroppedAndReported() throws Exception {
        // UID, SUMMARY, DTSTART + filler = MAX_PROPERTIES
        String atLimit = event("at", fill(ICalReader.MAX_PROPERTIES - 3, "DTSTART:20261202T100000Z"));
        String over = event("over", fill(ICalReader.MAX_PROPERTIES - 2, "DTSTART:20261202T100000Z"));
        ICalReader.Result result = ICalReader.read(calendar(atLimit + over), "src");

        List<RawComponent> events = result.components().stream().filter(c -> c.name().equals("VEVENT")).toList();
        assertThat(events).hasSize(2);
        assertThat(events.get(0).properties()).hasSize(ICalReader.MAX_PROPERTIES);
        assertThat(events.get(1).properties()).hasSize(ICalReader.MAX_PROPERTIES);
        assertThat(result.problems()).extracting(FeedProblem::message)
                .containsExactly("Ignored 1 properties of VEVENT beyond " + ICalReader.MAX_PROPERTIES);
    }

    private static String[] fill(int fillers, String last) {
        String[] lines = new String[fillers + 1];
        lines[0] = last;
        for (int i = 1; i <= fillers; i++) {
            lines[i] = "X-FILL:" + i;
        }
        return lines;
    }

    @Test
    void droppedPropertiesDoNotHideLaterComponents() {
        StringBuilder body = new StringBuilder("BEGIN:VEVENT\r\nUID:noisy\r\nDTSTART:20261202T100000Z\r\n");
        body.append("X-A:1\r\n".repeat(50_000)).append("END:VEVENT\r\n");
        body.append(event("good", "DTSTART:20261203T100000Z"));
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", calendar(body.toString()), WINDOW, FETCHED);

        assertThat(uids(snapshot)).contains("good", "noisy");
        assertThat(messages(snapshot)).anyMatch(m -> m.startsWith("Ignored " + (50_000 + 2 - ICalReader.MAX_PROPERTIES)
                + " properties of VEVENT"));
    }

    @Test
    void scanStopsAfterTheLineCapAndReportsIt() {
        List<FeedProblem> problems = new java.util.ArrayList<>();
        String text = "A:1\r\n".repeat(10);
        assertThat(ICalReader.scan(text, 0, 10, 100, true, "src", problems)).hasSize(10);
        assertThat(problems).isEmpty();
        assertThat(ICalReader.scan(text + "B:2\r\n", 0, 10, 100, true, "src", problems)).hasSize(10);
        assertThat(problems).extracting(FeedProblem::message)
                .containsExactly("Document has more than 10 content lines; the rest is ignored");
    }

    @Test
    void documentBeyondTheLineCapKeepsWhatCameBefore() {
        StringBuilder body = new StringBuilder(event("first", "DTSTART:20261202T100000Z"));
        // many small components: each line counts, no per-component property cap is reached
        String filler = "BEGIN:VTODO\r\nUID:t\r\nEND:VTODO\r\n";
        body.append(filler.repeat(ICalReader.MAX_LINES / 3 + 10));
        body.append(event("late", "DTSTART:20261203T100000Z"));
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", calendar(body.toString()), WINDOW, FETCHED);

        assertThat(uids(snapshot)).containsExactly("first");
        assertThat(messages(snapshot)).anyMatch(m -> m.contains("more than " + ICalReader.MAX_LINES + " content lines"));
    }

    @Test
    void scanUnfoldsAndNormalizesWithoutCopyingTheText() {
        String text = "﻿begin:vcalendar\r\nDESCRIPTION:a\r\n b\n\tc\rSUMMARY:x\r\n\r\nend:VCALENDAR";
        int start = 1;
        assertThat(ICalReader.scan(text, start, 100, 100, true, "", new java.util.ArrayList<>()))
                .containsExactly("BEGIN:VCALENDAR", "DESCRIPTION:abc", "SUMMARY:x", "END:VCALENDAR");
        assertThat(ICalReader.indexOfIgnoreCase("xxBegin:VCalendar", "BEGIN:VCALENDAR", 0)).isEqualTo(2);
        assertThat(ICalReader.indexOfIgnoreCase("BEGIN:VCALENDA", "BEGIN:VCALENDAR", 0)).isEqualTo(-1);
    }

    // --- VTIMEZONE observances ------------------------------------------------------------------------

    private static String customZone(String tzid, String standardRule, String standardStart) {
        return "BEGIN:VTIMEZONE\r\nTZID:" + tzid + "\r\n"
                + "BEGIN:STANDARD\r\nDTSTART:" + standardStart + "\r\nTZOFFSETFROM:+0200\r\nTZOFFSETTO:+0100\r\n"
                + (standardRule == null ? "" : "RRULE:" + standardRule + "\r\n") + "END:STANDARD\r\n"
                + "BEGIN:DAYLIGHT\r\nDTSTART:19700329T020000\r\nTZOFFSETFROM:+0100\r\nTZOFFSETTO:+0200\r\n"
                + "RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU\r\nEND:DAYLIGHT\r\nEND:VTIMEZONE\r\n";
    }

    private static Optional<String> rejected(String standardRule, String standardStart) throws Exception {
        RawComponent zone = ICalReader.read(calendar(customZone("Custom", standardRule, standardStart)), "")
                .components().stream().filter(c -> c.name().equals("VTIMEZONE")).findFirst().orElseThrow();
        return TimeZoneResolver.rejectObservances(zone);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU",
            "FREQ=YEARLY;BYDAY=1SU;BYMONTH=11;UNTIL=20061029T060000Z",
            "FREQ=YEARLY;BYMONTH=4;BYDAY=SU;BYMONTHDAY=8,9,10,11,12,13,14",
            "FREQ=YEARLY;BYMONTH=10;BYDAY=+5SU;COUNT=1000",
            "FREQ=YEARLY;BYMONTH=10;BYMONTHDAY=25",
            // Outlook / Exchange
            "FREQ=YEARLY;INTERVAL=1;BYDAY=-1SU;BYMONTH=10",
            "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU;WKST=SU",
            // Lotus Notes: the DTSTART time repeated
            "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU;BYHOUR=3;BYMINUTE=0"})
    void realObservanceRulesAreAccepted(String rule) throws Exception {
        assertThat(rejected(rule, "19701025T030000")).isEmpty();
        assertThat(rejected(null, "19701025T030000")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "FREQ=SECONDLY;BYWEEKNO=1",
            "FREQ=DAILY",
            "FREQ=YEARLY;BYMONTH=3,10;BYDAY=-1SU",
            "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU,1SU",
            "FREQ=YEARLY;BYMONTH=10;BYDAY=SU",
            "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU;COUNT=1001",
            "FREQ=YEARLY;BYMONTH=4;BYDAY=SU;BYMONTHDAY=8,9,10,11,12,13,14,15",
            "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU;BYHOUR=1",
            "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU;BYHOUR=3,4",
            "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU;BYMINUTE=30",
            "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU;INTERVAL=2",
            "FREQ=YEARLY;BYMONTH=10;BYMONTH=10",
            "FREQ=YEARLY;BYYEARDAY=300"})
    void everyOtherObservanceRuleIsRejected(String rule) throws Exception {
        assertThat(rejected(rule, "19701025T030000")).isPresent();
    }

    @Test
    void observanceStartBefore1600IsRejected() throws Exception {
        assertThat(rejected("FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU", "16000101T000000")).isEmpty();
        assertThat(rejected("FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU", "15991231T000000")).isPresent();
        assertThat(rejected("FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU", "")).isPresent();
    }

    @Test
    void rejectedVTimeZoneMakesTheZoneUnknownAndTheEventFloating() {
        String ics = calendar(customZone("Custom", "FREQ=SECONDLY;BYWEEKNO=1", "19700115T000000")
                + event("tz-user", "DTSTART;TZID=Custom:20261202T100000"));
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics, WINDOW, FETCHED);

        assertThat(uids(snapshot)).containsExactly("tz-user");
        assertThat(snapshot.events().getFirst().start().toInstant())
                .isEqualTo(LocalDate.of(2026, 12, 2).atTime(10, 0).atZone(WINDOW.zone()).toInstant());
        assertThat(messages(snapshot)).anyMatch(m -> m.startsWith("Unsupported VTIMEZONE 'Custom'")
                && m.contains("FREQ=YEARLY"));
    }

    @Test
    void acceptedCustomVTimeZoneIsUsed() {
        String ics = calendar(customZone("Custom", "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU", "19701025T030000")
                + event("tz-user", "DTSTART;TZID=Custom:20261202T100000"));
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics, WINDOW, FETCHED);

        assertThat(snapshot.problems()).isEmpty();
        assertThat(snapshot.events().getFirst().start().toInstant()).isEqualTo(Instant.parse("2026-12-02T09:00:00Z"));
    }

    @Test
    void anEvolutionRuleWithAnXNamePartKeepsItsSeries() {
        String ics = calendar(event("evo", "DTSTART;TZID=Europe/Berlin:20261005T090000",
                "RRULE:FREQ=WEEKLY;BYDAY=MO;COUNT=60;X-EVOLUTION-ENDDATE=20271129T080000Z"));
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics, WINDOW, FETCHED);

        assertThat(snapshot.events()).extracting(e -> e.start().toInstant())
                .containsExactly(Instant.parse("2026-12-07T08:00:00Z"), Instant.parse("2026-12-14T08:00:00Z"));
        assertThat(messages(snapshot)).anyMatch(m -> m.contains("Ignored RRULE extension part(s) X-EVOLUTION-ENDDATE"));
    }

    @Test
    void outlookCustomVTimeZoneWithIntervalOneIsUsed() {
        // US Eastern rules under a TZID that is neither IANA nor a Windows name, as Outlook writes them
        String zone = "BEGIN:VTIMEZONE\r\nTZID:Customized Time Zone\r\n"
                + "BEGIN:STANDARD\r\nDTSTART:16011104T020000\r\nTZOFFSETFROM:-0400\r\nTZOFFSETTO:-0500\r\n"
                + "RRULE:FREQ=YEARLY;INTERVAL=1;BYDAY=1SU;BYMONTH=11\r\nEND:STANDARD\r\n"
                + "BEGIN:DAYLIGHT\r\nDTSTART:16010311T020000\r\nTZOFFSETFROM:-0500\r\nTZOFFSETTO:-0400\r\n"
                + "RRULE:FREQ=YEARLY;INTERVAL=1;BYDAY=2SU;BYMONTH=3\r\nEND:DAYLIGHT\r\nEND:VTIMEZONE\r\n";
        String ics = calendar(zone + event("tz-outlook", "DTSTART;TZID=Customized Time Zone:20261208T100000"));
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics, WINDOW, FETCHED);

        assertThat(snapshot.problems()).isEmpty();
        assertThat(snapshot.events().getFirst().start().toInstant()).isEqualTo(Instant.parse("2026-12-08T15:00:00Z"));
    }

    @Test
    void atMostFiftyDistinctVTimeZonesPerPayload() {
        StringBuilder body = new StringBuilder();
        int zones = CalendarExpander.MAX_VTIMEZONES + 1;
        for (int i = 1; i <= zones; i++) {
            body.append(customZone("Z" + i, "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU", "19701025T030000"));
        }
        // a repeated definition of a known TZID does not count
        body.append(customZone("Z1", "FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU", "19701025T030000"));
        body.append(event("last-kept", "DTSTART;TZID=Z" + (zones - 1) + ":20261202T100000"));
        body.append(event("dropped", "DTSTART;TZID=Z" + zones + ":20261202T100000"));
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", calendar(body.toString()), WINDOW, FETCHED);

        Map<String, Instant> starts = new java.util.HashMap<>();
        snapshot.events().forEach(e -> starts.put(e.uid(), e.start().toInstant()));
        assertThat(starts.get("last-kept")).isEqualTo(Instant.parse("2026-12-02T09:00:00Z"));
        assertThat(starts).containsKey("dropped");
        assertThat(messages(snapshot)).contains("Ignored 1 VTIMEZONE definition(s) beyond "
                + CalendarExpander.MAX_VTIMEZONES + " distinct TZIDs; events using them get a known zone by name or none");
        assertThat(messages(snapshot)).anyMatch(m -> m.startsWith("Unknown time zone 'Z" + zones + "'"));
    }

    // --- RRULE handed to ical4j ----------------------------------------------------------------------

    @Test
    void repeatedRulePartIsReportedAsInvalidAndOtherEventsStay() {
        String ics = calendar(event("bad", "DTSTART:20261202T100000Z", "RRULE:FREQ=DAILY;BYDAY=MO;BYDAY=TU")
                + event("good", "DTSTART:20261203T100000Z"));
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics, WINDOW, FETCHED);

        assertThat(uids(snapshot)).containsExactly("good");
        assertThat(snapshot.problems()).filteredOn(p -> p.uid().equals("bad")).extracting(FeedProblem::message)
                .singleElement().asString().contains("invalid RRULE").contains("BYDAY occurs more than once");
    }

    @Test
    void duplicateListEntriesExpandLikeTheDistinctList() {
        String ics = calendar(event("dup", "DTSTART:20261201T080000Z", "RRULE:FREQ=DAILY;COUNT=3;BYHOUR=8,8,+9"));
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics, WINDOW, FETCHED);

        assertThat(snapshot.problems()).isEmpty();
        assertThat(snapshot.events()).extracting(e -> e.start().toInstant()).containsExactly(
                Instant.parse("2026-12-01T08:00:00Z"), Instant.parse("2026-12-01T09:00:00Z"),
                Instant.parse("2026-12-02T08:00:00Z"));
    }

    @Test
    void exRuleIsIgnoredAndReported() {
        String ics = calendar(event("ex", "DTSTART:20261201T080000Z", "RRULE:FREQ=DAILY;COUNT=2",
                "EXRULE:FREQ=SECONDLY;BYSETPOS=" + "1,".repeat(5_000) + "1"));
        CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics, WINDOW, FETCHED);

        assertThat(snapshot.events()).hasSize(2);
        assertThat(messages(snapshot)).containsExactly("Ignored EXRULE (deprecated since RFC 5545)");
    }
}
