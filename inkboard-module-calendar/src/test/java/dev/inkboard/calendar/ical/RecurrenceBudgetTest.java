package dev.inkboard.calendar.ical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.inkboard.calendar.model.CalendarEvent;
import dev.inkboard.calendar.model.CalendarSnapshot;
import dev.inkboard.calendar.model.ExpansionWindow;
import dev.inkboard.calendar.model.FeedProblem;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class RecurrenceBudgetTest {

    private static String seq(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(Integer::toString).collect(Collectors.joining(","));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "FREQ=DAILY | 1",
            "FREQ=WEEKLY;BYDAY=MO,WE,FR | 3",
            "FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1 | 25",
            "FREQ=MONTHLY;BYDAY=2TU | 1",
            "FREQ=YEARLY;BYMONTH=11;BYDAY=4TH | 1",
            "FREQ=YEARLY;BYMONTH=1,4,7,10;BYDAY=MO | 20",
            "FREQ=YEARLY;BYDAY=MO | 53",
            "FREQ=YEARLY;BYWEEKNO=1,20 | 14",
            "FREQ=YEARLY;BYWEEKNO=20;BYDAY=MO,TU | 2",
            "FREQ=DAILY;BYHOUR=8,12,18;BYMINUTE=0,30 | 6",
            "FREQ=HOURLY;BYHOUR=8,9;BYMINUTE=0,15,30,45 | 8",
            "FREQ=SECONDLY;BYSECOND=1,2,3;BYMONTHDAY=1,2 | 6",
            "FREQ=YEARLY;BYYEARDAY=1,100,200 | 3"
    })
    void estimatesThePerPeriodSet(String rule, long expected) {
        assertThat(RecurrenceBudget.periodSetSize(rule)).isEqualTo(expected);
    }

    @Test
    void hugeByListsAreRejectedForEveryFrequency() {
        String time = ";BYHOUR=" + seq(0, 23) + ";BYMINUTE=" + seq(0, 59) + ";BYSECOND=" + seq(0, 59);
        for (String rule : new String[] {
                "FREQ=YEARLY;BYMONTH=" + seq(1, 12) + ";BYMONTHDAY=" + seq(1, 31) + time,
                "FREQ=MONTHLY;BYMONTHDAY=" + seq(1, 31) + time,
                "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR,SA,SU" + time,
                "FREQ=DAILY" + time,
                "FREQ=YEARLY;BYYEARDAY=" + seq(1, 366) + ";BYHOUR=" + seq(0, 23) + ";BYMINUTE=0,30"}) {
            // either too long (strict syntax) or too many dates per period
            assertThatThrownBy(() -> RecurrenceBudget.check(rule))
                    .isInstanceOf(IllegalArgumentException.class)
                    .message().containsAnyOf("dates per period", "characters long");
        }
        assertThatThrownBy(() -> RecurrenceBudget.check("FREQ=DAILY" + time)).hasMessageContaining("dates per period");
        // HOURLY expands only minutes and seconds: 3,600 per hour is fine
        RecurrenceBudget.check("FREQ=HOURLY;BYMINUTE=" + seq(0, 59) + ";BYSECOND=" + seq(0, 59));
    }

    @Test
    void strictSyntaxRejectsRepeatedPartsLongRulesAndOversizedOrDuplicateLists() {
        assertThatThrownBy(() -> RecurrenceBudget.check("FREQ=YEARLY;BYDAY=MO;BYDAY=TU"))
                .hasMessageContaining("BYDAY occurs more than once");
        assertThatThrownBy(() -> RecurrenceBudget.check("FREQ=DAILY;FREQ=DAILY")).hasMessageContaining("more than once");
        // duplicate list entries are removed: ical4j only gets the canonical rule
        assertThat(RecurrenceBudget.canonical("FREQ=DAILY;BYHOUR=1,+1,2,1;BYSETPOS=1,1")).isEqualTo(
                "FREQ=DAILY;BYHOUR=1,2;BYSETPOS=1");
        assertThat(RecurrenceBudget.costPerPeriod(RecurrenceBudget.strictParts(
                "FREQ=DAILY;BYSETPOS=" + "1,".repeat(200) + "1"))).isEqualTo(1);
        // the cap counts distinct entries: 24 hours repeated are still 24
        assertThat(RecurrenceBudget.strictParts("FREQ=DAILY;BYHOUR=" + seq(0, 23) + "," + seq(0, 23)).get("BYHOUR"))
                .isEqualTo(seq(0, 23));
        assertThatThrownBy(() -> RecurrenceBudget.check("FREQ=DAILY;BYHOUR=1,,2")).hasMessageContaining("empty entry");
        assertThatThrownBy(() -> RecurrenceBudget.check("FREQ=DAILY;COUNT")).hasMessageContaining("without value");
        assertThatThrownBy(() -> RecurrenceBudget.check("COUNT=3")).hasMessageContaining("without FREQ");
        assertThatThrownBy(() -> RecurrenceBudget.check("FREQ=FORTNIGHTLY")).hasMessageContaining("Unknown FREQ");

        // length: exactly 512 is accepted, 513 is not
        String padded = "FREQ=DAILY;INTERVAL=" + "0".repeat(RecurrenceBudget.MAX_RULE_LENGTH - 21) + "1";
        assertThat(padded).hasSize(RecurrenceBudget.MAX_RULE_LENGTH);
        RecurrenceBudget.check(padded);
        assertThatThrownBy(() -> RecurrenceBudget.check(padded + "0")).hasMessageContaining("513 characters long");
    }

    @ParameterizedTest
    @CsvSource({"BYSECOND, 0, 60", "BYMINUTE, 0, 59", "BYHOUR, 0, 23", "BYMONTH, 1, 12"})
    void byListsUpToTheirNaturalSizeAreAcceptedOneMoreIsNot(String part, int from, int to) {
        String full = seq(from, to);
        assertThat(RecurrenceBudget.strictParts("FREQ=YEARLY;" + part + "=" + full)).containsKey(part);
        assertThatThrownBy(() -> RecurrenceBudget.strictParts("FREQ=YEARLY;" + part + "=" + full + "," + (to + 1)))
                .hasMessageContaining("possible");
    }

    @Test
    void longByListsAreCappedAtTheirNaturalSize() {
        assertThat(RecurrenceBudget.maxListSize("BYMONTHDAY")).isEqualTo(62);
        assertThat(RecurrenceBudget.maxListSize("BYYEARDAY")).isEqualTo(732);
        assertThat(RecurrenceBudget.maxListSize("BYWEEKNO")).isEqualTo(106);
        assertThat(RecurrenceBudget.maxListSize("BYSETPOS")).isEqualTo(366);
        assertThat(RecurrenceBudget.maxListSize("BYDAY")).isEqualTo(100);
        // 62 month days fit into 512 characters and are accepted by the syntax, 63 are not possible
        String days = seq(1, 31) + "," + IntStream.rangeClosed(1, 31).mapToObj(i -> "-" + i)
                .collect(Collectors.joining(","));
        assertThat(RecurrenceBudget.strictParts("FREQ=MONTHLY;BYMONTHDAY=" + days)).containsKey("BYMONTHDAY");
    }

    @Test
    void bySetPosAndByDayListsAreChargedPerPeriod() {
        assertThat(RecurrenceBudget.costPerPeriod(RecurrenceBudget.strictParts("FREQ=DAILY;BYSETPOS=1,2,3")))
                .isEqualTo(3);
        // MONTHLY: 2 weekdays x 5 per month = 10 candidates, the BYDAY list walked per candidate set: x 2
        assertThat(RecurrenceBudget.costPerPeriod(RecurrenceBudget.strictParts("FREQ=MONTHLY;BYDAY=MO,TU;BYSETPOS=-1")))
                .isEqualTo(10 * 2);
        assertThat(RecurrenceBudget.costPerPeriod(RecurrenceBudget.strictParts("FREQ=WEEKLY;BYDAY=MO,TU"))).isEqualTo(2);
    }

    @Test
    void finishedCountSeriesAreChargedOnlyUpToTheirLastPossiblePeriod() {
        LocalDateTime seed = LocalDateTime.of(2010, 1, 5, 9, 0);
        LocalDateTime from = LocalDateTime.of(2026, 11, 30, 0, 0);
        LocalDateTime to = LocalDateTime.of(2026, 12, 15, 0, 0);
        // never-empty periods: at most COUNT + 1 periods (+2)
        assertThat(RecurrenceBudget.walkWork("FREQ=WEEKLY;COUNT=10;BYDAY=TU,TH", seed, from, to)).isEqualTo((11 + 2) * 2);
        // periods may be empty (BYMONTHDAY=31): every hit may follow up to 1,000 empty periods, so the walk
        // to the window is the smaller bound here
        long walk = ChronoUnit.MONTHS.between(seed, to) + 2;
        assertThat(RecurrenceBudget.walkWork("FREQ=MONTHLY;COUNT=10;BYMONTHDAY=31", seed, from, to)).isEqualTo(walk);
        assertThat(RecurrenceBudget.neverEmpty(RecurrenceBudget.strictParts("FREQ=MONTHLY;BYMONTHDAY=28"))).isTrue();
        assertThat(RecurrenceBudget.neverEmpty(RecurrenceBudget.strictParts("FREQ=MONTHLY;BYMONTHDAY=29"))).isFalse();
        assertThat(RecurrenceBudget.neverEmpty(RecurrenceBudget.strictParts("FREQ=DAILY;BYMONTH=1"))).isFalse();
        assertThat(RecurrenceBudget.neverEmpty(RecurrenceBudget.strictParts("FREQ=MONTHLY;BYDAY=2TU"))).isFalse();
        assertThat(RecurrenceBudget.neverEmpty(RecurrenceBudget.strictParts("FREQ=YEARLY;BYMONTH=3;BYDAY=SU"))).isTrue();
    }

    @Test
    void onlyKnownShapesAreAccepted() {
        assertThatThrownBy(() -> RecurrenceBudget.check("FREQ=SECONDLY;BYWEEKNO=1"))
                .hasMessageContaining("BYWEEKNO is only allowed with FREQ=YEARLY");
        assertThatThrownBy(() -> RecurrenceBudget.check("FREQ=MONTHLY;BYWEEKNO=1,2"))
                .hasMessageContaining("BYWEEKNO");
        assertThatThrownBy(() -> RecurrenceBudget.check("RSCALE=CHINESE;FREQ=YEARLY"))
                .hasMessageContaining("RSCALE is not supported");
        // x-name parts are dropped (Evolution's X-EVOLUTION-ENDDATE), never passed to ical4j
        RecurrenceBudget.check("FREQ=YEARLY;X-FOO=1");
        assertThat(RecurrenceBudget.canonical("FREQ=WEEKLY;BYDAY=MO;X-EVOLUTION-ENDDATE=20271231T090000Z;COUNT=3"))
                .isEqualTo("FREQ=WEEKLY;BYDAY=MO;COUNT=3");
        assertThat(RecurrenceBudget.extensionParts("FREQ=WEEKLY;x-a=1;X-B=2")).containsExactly("X-A", "X-B");
        RecurrenceBudget.check("FREQ=YEARLY;BYWEEKNO=1,1,1;BYDAY=MO;WKST=SU;INTERVAL=2;UNTIL=20301231");
    }

    @Test
    void walkWorkCountsFromWhereIcal4jReallyStarts() {
        LocalDateTime seed = LocalDateTime.of(2023, 1, 1, 0, 0);
        LocalDateTime from = LocalDateTime.of(2026, 1, 11, 0, 0);
        LocalDateTime to = LocalDateTime.of(2026, 1, 20, 0, 0);

        // no COUNT: ical4j jumps to 2 intervals before the range start by itself
        assertThat(RecurrenceBudget.walkWork("FREQ=DAILY;BYHOUR=8,9", seed, from, to)).isEqualTo((11 + 2) * 2);
        // COUNT: ical4j walks from DTSTART, but stops after COUNT candidates; these periods are never empty
        assertThat(RecurrenceBudget.walkWork("FREQ=DAILY;BYHOUR=8,9;COUNT=5", seed, from, to)).isEqualTo((6 + 2) * 2);
        // ... while a limiting part may leave periods empty: the walk from DTSTART (1,114 days) is the bound
        assertThat(RecurrenceBudget.walkWork("FREQ=DAILY;BYMONTH=1;COUNT=5", seed, from, to))
                .isEqualTo(ChronoUnit.DAYS.between(seed, to) + 2);
        // COUNT with a BY part at SECONDLY from 2023: about 95 million periods x 12
        assertThatThrownBy(() -> RecurrenceBudget.walkWork(
                "FREQ=SECONDLY;COUNT=2000000000;BYMONTH=1,2,3,4,5,6,7,8,9,10,11,12", seed, from, to))
                .hasMessageContaining("candidate dates to reach the window");
        // sub-daily FREQ on an all-day series
        assertThatThrownBy(() -> RecurrenceBudget.walkWork("FREQ=HOURLY", LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 1, 11), LocalDate.of(2026, 1, 20))).hasMessageContaining("all-day");
    }

    @Test
    void manySeriesShareOnePayloadBudgetAndSingleEventsSurvive() {
        StringBuilder ics = new StringBuilder("BEGIN:VCALENDAR\r\n");
        ics.append("BEGIN:VEVENT\r\nUID:first-series\r\nDTSTART:20261201T000000Z\r\nRRULE:FREQ=DAILY\r\nEND:VEVENT\r\n");
        for (int i = 0; i < 2_000; i++) {
            ics.append("BEGIN:VEVENT\r\nUID:m").append(i)
                    .append("\r\nDTSTART:20261201T000000Z\r\nRRULE:FREQ=MINUTELY\r\nEND:VEVENT\r\n");
        }
        ics.append("BEGIN:VEVENT\r\nUID:good\r\nDTSTART:20261201T100000Z\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n");

        CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics.toString(),
                ExpansionWindow.days(LocalDate.of(2026, 12, 1), 7, ZoneId.of("UTC")), Instant.EPOCH);

        assertThat(snapshot.events()).extracting(CalendarEvent::uid).contains("good", "first-series");
        assertThat(snapshot.events()).hasSizeLessThanOrEqualTo(CalendarExpander.MAX_EVENTS_PER_PAYLOAD);
        assertThat(snapshot.events().stream().filter(e -> e.uid().equals("m0")))
                .hasSize(CalendarExpander.MAX_OCCURRENCES_PER_SERIES);
        assertThat(snapshot.problems()).extracting(FeedProblem::message)
                .anySatisfy(m -> assertThat(m).startsWith("Feed too large: only partly expanded"));
    }

    @Test
    void overflowingProductSaturates() {
        // such lists cannot pass the strict syntax any more; the arithmetic still saturates
        java.util.Map<String, String> parts = new java.util.LinkedHashMap<>();
        String many = IntStream.range(0, 100_000).mapToObj(Integer::toString).collect(Collectors.joining(","));
        parts.put("FREQ", "YEARLY");
        for (String name : new String[] {"BYMONTH", "BYMONTHDAY", "BYYEARDAY", "BYWEEKNO", "BYHOUR", "BYMINUTE"}) {
            parts.put(name, many);
        }
        assertThat(RecurrenceBudget.periodSetSize(parts)).isEqualTo(Long.MAX_VALUE);
        assertThat(RecurrenceBudget.times(Long.MAX_VALUE / 2, 3)).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void rejectedSeriesIsReportedAndOtherEventsStay() {
        String ics = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:bomb\r\nDTSTART:20261201T000000Z\r\nRRULE:FREQ=DAILY;BYHOUR="
                + seq(0, 23) + ";BYMINUTE=" + seq(0, 59) + ";BYSECOND=" + seq(0, 59) + "\r\nEND:VEVENT\r\n"
                + "BEGIN:VEVENT\r\nUID:override\r\nRECURRENCE-ID:20261202T100000Z\r\nDTSTART:20261202T110000Z\r\n"
                + "RRULE:FREQ=MONTHLY;BYMONTHDAY=" + seq(1, 31) + ";BYHOUR=" + seq(0, 23) + ";BYMINUTE=" + seq(0, 59)
                + "\r\nEND:VEVENT\r\n"
                + "BEGIN:VEVENT\r\nUID:two\r\nDTSTART:20261201T100000Z\r\nRRULE:FREQ=WEEKLY;COUNT=2\r\n"
                + "RRULE:FREQ=DAILY\r\nEND:VEVENT\r\n"
                + "BEGIN:VEVENT\r\nUID:good\r\nDTSTART:20261203T100000Z\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n";

        CalendarSnapshot snapshot = CalendarExpander.expand("cal", ics,
                ExpansionWindow.days(LocalDate.of(2026, 12, 1), 14, ZoneId.of("UTC")), Instant.EPOCH);

        assertThat(snapshot.events()).extracting(CalendarEvent::uid).containsExactly("two", "good", "two");
        assertThat(snapshot.problems()).extracting(FeedProblem::uid).contains("bomb", "override", "two");
        assertThat(snapshot.problems()).filteredOn(p -> p.uid().equals("two")).extracting(FeedProblem::message)
                .singleElement().asString().contains("additional RRULE");
    }
}
