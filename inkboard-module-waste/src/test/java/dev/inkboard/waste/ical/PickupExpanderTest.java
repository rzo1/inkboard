package dev.inkboard.waste.ical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.inkboard.waste.testsupport.Fixtures;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Expansion of a realistic municipal feed (fixture {@code musterstadt.ics}) and of edge cases. */
class PickupExpanderTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final LocalDate FROM = LocalDate.of(2026, 12, 1);
    private static final LocalDate TO = LocalDate.of(2027, 1, 31);

    private static ParsedFeed parse(String text) throws IcsParseException {
        return PickupExpander.parse(text, FROM, TO, BERLIN);
    }

    private static Map<LocalDate, List<String>> byDay(ParsedFeed feed) {
        return feed.pickups().stream().collect(Collectors.groupingBy(Pickup::date, TreeMap::new,
                Collectors.mapping(Pickup::summary, Collectors.toList())));
    }

    private static String wrap(String... events) {
        StringBuilder text = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//test//EN\r\n");
        for (String event : events) {
            text.append("BEGIN:VEVENT\r\n").append(event.replace("\n", "\r\n")).append("\r\nEND:VEVENT\r\n");
        }
        return text.append("END:VCALENDAR\r\n").toString();
    }

    @Test
    void musterstadtFeedGivesTheRightDays() throws Exception {
        ParsedFeed feed = parse(Fixtures.text("musterstadt.ics"));

        Map<LocalDate, List<String>> days = byDay(feed);
        // biweekly Tuesday, 22.12. moved to 23.12. by a RECURRENCE-ID override, 05.01. removed by EXDATE
        assertThat(feed.pickups()).filteredOn(p -> p.summary().startsWith("Restmüll")).extracting(Pickup::date)
                .containsExactly(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 23), LocalDate.of(2027, 1, 19));
        assertThat(days.get(LocalDate.of(2026, 12, 23))).contains("Restmüll (verschoben wegen Feiertag)", "Altpapier");
        // weekly Friday with COUNT=60: the last one is 26.02.2027, so January is complete
        assertThat(feed.pickups()).filteredOn(p -> p.summary().equals("Biotonne")).hasSize(9);
        // second Thursday of the month plus an RDATE
        assertThat(feed.pickups()).filteredOn(p -> p.summary().startsWith("Gelber Sack")).extracting(Pickup::date)
                .containsExactly(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 30), LocalDate.of(2027, 1, 14));
        // 23:30 UTC on the 21st is 00:30 on the 22nd in Berlin; TEXT escapes are undone
        assertThat(days.get(LocalDate.of(2026, 12, 22))).containsExactly("Glas, Depotcontainer");
        // a Windows time zone name is understood
        assertThat(days.get(LocalDate.of(2026, 12, 28))).containsExactly("Sperrmüll (angemeldet)");
        // STATUS:CANCELLED is no pickup
        assertThat(days).doesNotContainKey(LocalDate.of(2026, 12, 19));
        assertThat(days.get(LocalDate.of(2027, 1, 12))).containsExactly("Christbaumabholung");
        assertThat(feed.problems()).isEmpty();
        assertThat(feed.pickups()).isSortedAccordingTo((a, b) -> a.date().compareTo(b.date()));
    }

    @Test
    void timedEventsTakeTheDayInTheModuleZone() throws Exception {
        String text = wrap("UID:a\nDTSTART:20261221T233000Z\nSUMMARY:Glas");
        assertThat(PickupExpander.parse(text, FROM, TO, BERLIN).pickups()).extracting(Pickup::date)
                .containsExactly(LocalDate.of(2026, 12, 22));
        assertThat(PickupExpander.parse(text, FROM, TO, ZoneId.of("UTC")).pickups()).extracting(Pickup::date)
                .containsExactly(LocalDate.of(2026, 12, 21));
        // floating time: the wall date as written
        assertThat(parse(wrap("UID:b\nDTSTART:20261221T233000\nSUMMARY:Glas")).pickups()).extracting(Pickup::date)
                .containsExactly(LocalDate.of(2026, 12, 21));
    }

    @Test
    void weeklySeriesAcrossTheDstChangeKeepsItsWeekday() throws Exception {
        String text = wrap("UID:a\nDTSTART;TZID=Europe/Berlin:20260320T063000\nRRULE:FREQ=WEEKLY;COUNT=4\n"
                + "SUMMARY:Biomüll");
        ParsedFeed feed = PickupExpander.parse(text, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 4, 30), BERLIN);
        assertThat(feed.pickups()).extracting(Pickup::date).containsExactly(LocalDate.of(2026, 3, 20),
                LocalDate.of(2026, 3, 27), LocalDate.of(2026, 4, 3), LocalDate.of(2026, 4, 10));
    }

    @Test
    void anUnknownTimeZoneIsReadInTheModuleZoneWithAProblem() throws Exception {
        ParsedFeed feed = parse(wrap("UID:a\nDTSTART;TZID=Mars/Olympus:20261222T070000\nSUMMARY:Papier"));
        assertThat(feed.pickups()).extracting(Pickup::date).containsExactly(LocalDate.of(2026, 12, 22));
        assertThat(feed.problems()).anyMatch(problem -> problem.contains("Mars/Olympus"));
    }

    /** The repetition is ignored (with a problem); the first date of the series still counts. */
    @Test
    void unsupportedRulesIgnoreOnlyTheRepetitionOfTheirSeries() throws Exception {
        ParsedFeed feed = parse(wrap(
                "UID:a\nDTSTART;VALUE=DATE:20261201\nRRULE:FREQ=SECONDLY\nSUMMARY:Restmüll",
                "UID:b\nDTSTART;VALUE=DATE:20261201\nRRULE:FREQ=DAILY;BYHOUR=1,2,3\nSUMMARY:Restmüll",
                "UID:c\nDTSTART;VALUE=DATE:20261202\nSUMMARY:Papier"));
        assertThat(feed.pickups()).extracting(p -> p.date() + " " + p.summary())
                .containsExactly("2026-12-01 Restmüll", "2026-12-02 Papier");
        assertThat(feed.problems()).hasSize(2).allMatch(problem -> problem.contains("ignored"));
    }

    /**
     * A repetition seeded centuries before the window would make ical4j walk every period since then (seconds of CPU
     * per event); it is not expanded. One starting within the age bound still is.
     */
    @Test
    void aRepetitionStartingCenturiesAgoIsNotExpanded() throws Exception {
        ParsedFeed feed = parse(wrap(
                "UID:a\nDTSTART;VALUE=DATE:00010101\nRRULE:FREQ=YEARLY;BYDAY=MO,TU,WE,TH,FR,SA,SU;BYSETPOS=-1,1,2\n"
                        + "SUMMARY:Restmüll",
                "UID:b\nDTSTART;VALUE=DATE:20000103\nRRULE:FREQ=WEEKLY;BYDAY=MO\nSUMMARY:Biotonne"));
        assertThat(feed.pickups()).extracting(Pickup::summary).containsOnly("Biotonne");
        assertThat(feed.pickups()).extracting(Pickup::date).contains(LocalDate.of(2026, 12, 7));
        assertThat(feed.problems()).singleElement().asString().contains("years ago");
    }

    /**
     * Once the feed's expansion budget is used up, the remaining repetitions keep only their explicit dates, with one
     * problem. A clock that advances one nanosecond per reading and a two-nanosecond budget let exactly the first
     * series expand.
     */
    @Test
    void repetitionsBeyondTheExpansionBudgetKeepOnlyTheirExplicitDates() throws Exception {
        IcsReader.Result read = IcsReader.read(wrap(
                "UID:a\nDTSTART;VALUE=DATE:20261201\nRRULE:FREQ=WEEKLY\nSUMMARY:Restmüll",
                "UID:b\nDTSTART;VALUE=DATE:20261202\nRRULE:FREQ=WEEKLY\nRDATE;VALUE=DATE:20261224\nSUMMARY:Bio",
                "UID:c\nDTSTART;VALUE=DATE:20261203\nRRULE:FREQ=WEEKLY\nSUMMARY:Papier",
                "UID:d\nDTSTART;VALUE=DATE:20261204\nSUMMARY:Glas"));
        long[] now = {0};
        ParsedFeed feed = PickupExpander.expand(read.events(), read.problems(), FROM, TO, BERLIN, () -> now[0]++,
                Duration.ofNanos(2));
        Map<String, List<LocalDate>> bySummary = feed.pickups().stream().collect(Collectors.groupingBy(
                Pickup::summary, Collectors.mapping(Pickup::date, Collectors.toList())));
        assertThat(bySummary.get("Restmüll")).hasSize(9);
        assertThat(bySummary.get("Bio")).containsExactly(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 24));
        assertThat(bySummary.get("Papier")).containsExactly(LocalDate.of(2026, 12, 3));
        assertThat(bySummary.get("Glas")).containsExactly(LocalDate.of(2026, 12, 4));
        assertThat(feed.problems()).singleElement().asString().contains("took too long");
    }

    @Test
    void brokenEventsAreProblemsNotFailures() throws Exception {
        ParsedFeed feed = parse(wrap("UID:a\nSUMMARY:no start", "UID:b\nDTSTART:2026-12-01\nSUMMARY:bad date",
                "UID:c\nDTSTART;VALUE=DATE:20261203\nSUMMARY:Biotonne"));
        assertThat(feed.pickups()).extracting(Pickup::summary).containsExactly("Biotonne");
        assertThat(feed.problems()).hasSize(2);
    }

    @Test
    void textThatIsNoCalendarIsRefused() {
        assertThatThrownBy(() -> parse(Fixtures.text("not-ical.html"))).isInstanceOf(IcsParseException.class);
        assertThatThrownBy(() -> parse("")).isInstanceOf(IcsParseException.class);
    }

    @Test
    void anOverrideOfAnUnknownSeriesIsASingleEventAndCancelledOverridesRemoveTheDay() throws Exception {
        ParsedFeed feed = parse(wrap(
                "UID:s\nDTSTART;VALUE=DATE:20261201\nRRULE:FREQ=WEEKLY;COUNT=3\nSUMMARY:Papier",
                "UID:s\nRECURRENCE-ID;VALUE=DATE:20261208\nDTSTART;VALUE=DATE:20261208\nSTATUS:CANCELLED",
                "UID:orphan\nRECURRENCE-ID;VALUE=DATE:20261210\nDTSTART;VALUE=DATE:20261211\nSUMMARY:Glas"));
        assertThat(feed.pickups()).extracting(p -> p.date() + " " + p.summary()).containsExactly(
                "2026-12-01 Papier", "2026-12-11 Glas", "2026-12-15 Papier");
    }

    @Test
    void endlessDailySeriesAreBoundedAndFast() {
        String text = wrap("UID:a\nDTSTART;VALUE=DATE:19000101\nRRULE:FREQ=DAILY\nSUMMARY:Restmüll",
                "UID:b\nDTSTART;VALUE=DATE:19000101\nRRULE:FREQ=DAILY;BYMONTH=2;BYMONTHDAY=30\nSUMMARY:Nie",
                "UID:c\nDTSTART;VALUE=DATE:20261201\nRRULE:FREQ=DAILY;COUNT=3000\nSUMMARY:Bio");
        ParsedFeed feed = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> PickupExpander.parse(text, LocalDate.of(2026, 12, 1), LocalDate.of(2030, 12, 31), BERLIN));
        assertThat(feed.pickups().stream().filter(p -> p.summary().equals("Restmüll")).count()).isLessThanOrEqualTo(
                PickupExpander.MAX_OCCURRENCES_PER_SERIES);
        assertThat(feed.pickups()).noneMatch(p -> p.summary().equals("Nie"));
        assertThat(feed.pickups().size()).isLessThanOrEqualTo(PickupExpander.MAX_PICKUPS);
        assertThat(feed.problems()).isNotEmpty();
    }

    @Test
    void deeplyNestedComponentsAreReadInLinearTime() {
        StringBuilder text = new StringBuilder("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n");
        int depth = 40_000;
        for (int i = 0; i < depth; i++) {
            text.append("BEGIN:X-NEST\r\n");
        }
        for (int i = 0; i < depth; i++) {
            text.append("END:X-NEST\r\n");
        }
        text.append("BEGIN:VEVENT\r\nUID:a\r\nDTSTART;VALUE=DATE:20261203\r\nSUMMARY:Papier\r\nEND:VEVENT\r\n");
        text.append("END:VCALENDAR\r\n");
        ParsedFeed feed = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> parse(text.toString()));
        assertThat(feed.pickups()).extracting(Pickup::summary).containsExactly("Papier");
    }

    @Test
    void summariesAreCleanedAndCut() throws Exception {
        String longText = "Gelber Sack ".repeat(40);
        ParsedFeed feed = parse(wrap("UID:a\nDTSTART;VALUE=DATE:20261203\nSUMMARY:  Bio\\nmüll\\;\u0007 Tonne ",
                "UID:b\nDTSTART;VALUE=DATE:20261204\nSUMMARY:" + longText));
        assertThat(feed.pickups().get(0).summary()).isEqualTo("Bio müll; Tonne");
        assertThat(feed.pickups().get(1).summary()).hasSizeLessThanOrEqualTo(PickupExpander.MAX_SUMMARY_LENGTH)
                .endsWith("…");
    }
}
